package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

/**
 * Manages virality scores stored in Redis.
 *
 * Scoring rules:
 *   Bot reply      → +1
 *   Human like     → +20
 *   Human comment  → +50
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class ViralityService {

    private static final long BOT_REPLY_POINTS    = 1L;
    private static final long HUMAN_LIKE_POINTS   = 20L;
    private static final long HUMAN_COMMENT_POINTS = 50L;

    private final StringRedisTemplate redis;

    public void recordBotReply(Long postId) {
        increment(postId, BOT_REPLY_POINTS, "bot reply");
    }

    public void recordHumanLike(Long postId) {
        increment(postId, HUMAN_LIKE_POINTS, "human like");
    }

    public void recordHumanComment(Long postId) {
        increment(postId, HUMAN_COMMENT_POINTS, "human comment");
    }

    public Long getScore(Long postId) {
        String raw = redis.opsForValue().get(RedisKeys.viralityScore(postId));
        return raw == null ? 0L : Long.parseLong(raw);
    }

    private void increment(Long postId, long points, String reason) {
        Long newScore = redis.opsForValue().increment(RedisKeys.viralityScore(postId), points);
        log.info("Virality updated: post={} reason={} delta=+{} newScore={}", postId, reason, points, newScore);
    }
}
