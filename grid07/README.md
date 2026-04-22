# Grid07 Backend Assignment

Spring Boot microservice implementing a post/comment API with Redis-based guardrails and a notification engine.

---

## Quick Start

```bash
# 1. Start Postgres + Redis
docker-compose up -d

# 2. Build and run
./mvnw spring-boot:run
```

The server starts on `http://localhost:8080`.

---

## Project Structure

```
src/main/java/com/grid07/
├── Grid07Application.java
├── config/
│   ├── RedisConfig.java      — RedisTemplate beans
│   └── RedisKeys.java        — All Redis key patterns (single source of truth)
├── model/                    — JPA entities (User, Bot, Post, Comment, PostLike)
├── repository/               — Spring Data JPA repositories
├── service/
│   ├── GuardrailService.java — Atomic Redis locks (core concurrency logic)
│   ├── ViralityService.java  — Real-time score updates
│   ├── NotificationService.java — Throttler + pending queue logic
│   └── PostService.java      — Orchestrator; coordinates all the above
├── controller/
│   ├── PostController.java   — POST /api/posts, /comments, /like
│   └── AdminController.java  — POST /api/users, /api/bots (seed data)
└── scheduler/
    └── NotificationSweeper.java — @Scheduled CRON (every 5 min)
```

---

## API Endpoints

| Method | Path | Description |
|--------|------|-------------|
| `POST` | `/api/users` | Create a user |
| `POST` | `/api/bots` | Create a bot |
| `POST` | `/api/posts` | Create a post (USER or BOT) |
| `GET` | `/api/posts/{id}` | Get post + virality score |
| `POST` | `/api/posts/{id}/comments` | Add comment (USER or BOT) |
| `POST` | `/api/posts/{id}/like` | Like a post (human only) |

Import `Grid07_API.postman_collection.json` for pre-built requests.

---

## How Thread Safety Is Guaranteed (Phase 2)

This is the most critical part of the implementation. The 200-concurrent-request test requires that the bot comment count stops at **exactly 100**, not 101 or 99.

### The Problem: Read-Then-Write Race Conditions

A naive implementation looks like this:

```java
// UNSAFE — TOCTOU race condition
long count = redis.opsForValue().get("post:1:bot_count");
if (count < 100) {
    redis.opsForValue().increment("post:1:bot_count");
    saveComment();
}
```

Under 200 concurrent threads, two (or more) threads can both read `99`, both pass the `< 100` check, and both write — resulting in `101`. This is a **Time Of Check To Time Of Use (TOCTOU)** race condition.

### The Solution: Atomic INCR-Then-Check

The `GuardrailService` uses Redis's `INCR` command, which is **atomic and single-threaded** at the Redis level. No two clients ever receive the same integer back from an `INCR`.

```java
// SAFE — atomic INCR first, check the returned value
Long newCount = redis.opsForValue().increment(botCountKey);  // atomic

if (newCount > 100) {
    redis.opsForValue().decrement(botCountKey);  // roll back
    throw new GuardrailException("Cap reached", 429);
}
// proceed to DB write
```

**Why this works:**
- Redis `INCR` is processed in Redis's single-threaded event loop — it is intrinsically serialised.
- Even if 200 threads call `INCR` at the exact same millisecond, Redis processes them one at a time. Each gets a unique return value: 1, 2, 3 ... 99, 100, 101, 102, ...
- Threads that receive a value ≤ 100 proceed to write to PostgreSQL.
- Threads that receive a value > 100 immediately `DECR` (rolling back) and return 429.
- The counter therefore never exceeds 100 in Redis, and since the DB write only happens after a successful guardrail check, the DB count also stays ≤ 100.

### Data Integrity: Redis → PostgreSQL Sync

`PostService.addBotComment()` uses a try/catch pattern (not a single `@Transactional`) to handle the case where Redis allows a slot but the DB write fails:

```java
guardrailService.checkAndAcquireBotSlot(...);  // increments Redis counter

try {
    persistBotComment(...);  // DB write inside @Transactional
} catch (Exception e) {
    guardrailService.releaseBotSlot(...);  // DECR Redis counter on DB failure
    throw e;
}
```

This ensures Redis counters and the PostgreSQL row count stay in sync even under failure.

### Statelessness

All counters, cooldowns, and notification queues are stored **exclusively in Redis**:

| State | Redis Key | TTL |
|-------|-----------|-----|
| Bot count per post | `post:{id}:bot_count` | None (permanent) |
| Bot-human cooldown | `cooldown:bot_{id}:human_{id}` | 10 minutes |
| User notification cooldown | `notif:cooldown:user_{id}` | 15 minutes |
| Pending notifications | `user:{id}:pending_notifs` | None (swept by CRON) |
| Virality score | `post:{id}:virality_score` | None (permanent) |

The Spring Boot application holds **zero state in memory** — no `HashMap`, no `static` variables. Restarting or horizontally scaling the app instances has no effect on correctness.

---

## Virality Scoring

| Interaction | Points |
|-------------|--------|
| Bot reply | +1 |
| Human like | +20 |
| Human comment | +50 |

Score is stored in Redis (`INCRBY`) and returned on every `GET /api/posts/{id}` response.

---

## Notification Engine

**On bot interaction:**
- If user has NO active cooldown → logs "Push Notification Sent to User X" + sets 15-min TTL key
- If user IS on cooldown → pushes message to `user:{id}:pending_notifs` (Redis List)

**CRON Sweeper (every 5 minutes):**
- Scans for all `user:*:pending_notifs` keys
- For each: pops all messages, logs `"Summarized Push Notification: Bot X and [N] others interacted with your posts."`
- Deletes the list

---

## Running the Race Condition Test

To simulate 200 concurrent bot requests (Apache Bench):

```bash
# First create a post and get its ID, then:
ab -n 200 -c 200 -p /tmp/bot_comment.json -T application/json \
   http://localhost:8080/api/posts/1/comments
```

Where `/tmp/bot_comment.json` contains:
```json
{
  "authorId": 1,
  "authorType": "BOT",
  "content": "Bot reply",
  "depthLevel": 1,
  "humanOwnerId": 1
}
```

Expected result: exactly 100 comments in PostgreSQL, ~100 HTTP 201s, ~100 HTTP 429s.
