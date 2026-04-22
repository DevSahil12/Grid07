package com.grid07.service;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.stereotype.Service;

import java.time.Duration;

/**
 * Handles notification throttling via Redis.
 *
 * Logic:
 *  - If user has NO active cooldown  → log "Push Notification Sent" + set 15-min cooldown.
 *  - If user IS on cooldown          → push message to Redis List (pending queue).
 *
 * The CRON sweeper (NotificationSweeper) drains those lists every 5 minutes.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class NotificationService {

    private static final long NOTIF_COOLDOWN_MINUTES = 15L;

    private final StringRedisTemplate redis;

    /**
     * Called whenever a bot interacts with a human's post.
     *
     * @param userId  the human user who owns the post
     * @param botName the name of the bot that interacted
     * @param postId  the post that was interacted with
     */
    public void handleBotInteraction(Long userId, String botName, Long postId) {
        String cooldownKey = RedisKeys.userNotifCooldown(userId);
        String message = "Bot " + botName + " replied to your post #" + postId;

        Boolean isOnCooldown = redis.hasKey(cooldownKey);

        if (Boolean.TRUE.equals(isOnCooldown)) {
            // User was recently notified — batch it
            String pendingKey = RedisKeys.userPendingNotifs(userId);
            redis.opsForList().rightPush(pendingKey, message);
            log.debug("Notification queued for user={}: {}", userId, message);
        } else {
            // First interaction in this window — send immediately and set cooldown
            log.info("Push Notification Sent to User {}: {}", userId, message);
            redis.opsForValue().set(cooldownKey, "1", Duration.ofMinutes(NOTIF_COOLDOWN_MINUTES));
        }
    }
}
