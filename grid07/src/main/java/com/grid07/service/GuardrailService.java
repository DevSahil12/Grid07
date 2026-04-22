package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * GuardrailService enforces all three Redis-based atomic caps before a bot
 * is allowed to interact with a post or comment.
 *
 * Thread Safety Approach
 * ──────────────────────
 * The key to passing the 200-concurrent-request race condition test is that
 * we NEVER do a read-then-write sequence. Doing:
 *
 *   long count = redis.opsForValue().get(key);  // read
 *   if (count < 100) redis.opsForValue().increment(key); // write
 *
 * ...creates a TOCTOU (Time Of Check To Time Of Use) race. Two threads can
 * both read "99", both decide it's under the cap, and both increment to 100
 * and 101 respectively, blowing the cap.
 *
 * Instead, we use Redis INCR atomically:
 *   1. Atomically increment the counter first.
 *   2. Check the RETURNED value from the increment.
 *   3. If the returned value > cap, atomically decrement back (DECR) and reject.
 *
 * This guarantees that exactly 100 comments are stored, even under 200
 * simultaneous requests, because Redis processes each INCR command serially
 * in its single-threaded event loop.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class GuardrailService {

    private static final long HORIZONTAL_CAP = 100L;
    private static final int VERTICAL_CAP = 20;
    private static final long COOLDOWN_MINUTES = 10L;

    private final StringRedisTemplate redis;

    /**
     * Checks all three guardrails for a bot comment attempt.
     * Returns true if the bot is allowed to comment; false otherwise.
     *
     * @param postId      the post being commented on
     * @param botId       the bot attempting to comment
     * @param humanId     the human who owns the post (for cooldown key)
     * @param depthLevel  the depth of the comment thread
     * @return true if all guardrails pass
     * @throws GuardrailException with a specific message if any guardrail is violated
     */
    public boolean checkAndAcquireBotSlot(Long postId, Long botId, Long humanId, int depthLevel) {
        // 1. Vertical cap check (pure read — depth is set by the caller, not concurrent)
        if (depthLevel > VERTICAL_CAP) {
            log.warn("Vertical cap exceeded: post={} depth={}", postId, depthLevel);
            throw new GuardrailException("Thread depth limit reached (max " + VERTICAL_CAP + " levels)", 429);
        }

        // 2. Cooldown check (EXISTS — atomic read)
        String cooldownKey = RedisKeys.botHumanCooldown(botId, humanId);
        Boolean onCooldown = redis.hasKey(cooldownKey);
        if (Boolean.TRUE.equals(onCooldown)) {
            log.warn("Cooldown active: bot={} human={}", botId, humanId);
            throw new GuardrailException("Bot is on cooldown with this user (10 min window)", 429);
        }

        // 3. Horizontal cap — ATOMIC INCR-THEN-CHECK pattern
        //
        // We increment FIRST. This is the critical section.
        // Redis INCR is O(1) and atomic — no two threads can get the same value back.
        String botCountKey = RedisKeys.botCount(postId);
        Long newCount = redis.opsForValue().increment(botCountKey);

        if (newCount == null || newCount > HORIZONTAL_CAP) {
            // We overshot — roll back the increment immediately
            redis.opsForValue().decrement(botCountKey);
            log.warn("Horizontal cap exceeded: post={} attempted_count={}", postId, newCount);
            throw new GuardrailException("Post has reached the maximum of " + HORIZONTAL_CAP + " bot replies", 429);
        }

        // All guardrails passed — set the cooldown TTL
        redis.opsForValue().set(cooldownKey, "1", Duration.ofMinutes(COOLDOWN_MINUTES));

        log.debug("Guardrails passed: post={} bot={} botCount={}", postId, botId, newCount);
        return true;
    }

    /**
     * Releases a previously acquired bot slot.
     * Called when the database write fails after a successful guardrail check,
     * to keep Redis and PostgreSQL counts in sync.
     */
    public void releaseBotSlot(Long postId, Long botId, Long humanId) {
        redis.opsForValue().decrement(RedisKeys.botCount(postId));
        redis.delete(RedisKeys.botHumanCooldown(botId, humanId));
        log.debug("Released bot slot: post={} bot={}", postId, botId);
    }

    /**
     * Custom exception carrying an HTTP status code so the controller
     * can map it directly to the correct 429 response.
     */
    public static class GuardrailException extends RuntimeException {
        private final int statusCode;

        public GuardrailException(String message, int statusCode) {
            super(message);
            this.statusCode = statusCode;
        }

        public int getStatusCode() {
            return statusCode;
        }
    }
}
