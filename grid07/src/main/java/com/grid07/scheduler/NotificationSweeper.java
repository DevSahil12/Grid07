package com.grid07.scheduler;

import com.grid07.config.RedisKeys;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.data.redis.core.StringRedisTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.util.List;
import java.util.Set;

@Component
@RequiredArgsConstructor
@Slf4j
public class NotificationSweeper {

    private final StringRedisTemplate redis;

    @Scheduled(fixedRate = 300_000)
    public void sweepPendingNotifications() {
        log.info("=== NotificationSweeper: starting sweep ===");
        Set<String> keys = redis.keys(RedisKeys.PENDING_NOTIFS_PATTERN);
        if (keys == null || keys.isEmpty()) {
            log.info("NotificationSweeper: no pending notifications found.");
            return;
        }
        for (String key : keys) {
            processUserQueue(key);
        }

        log.info("=== NotificationSweeper: sweep complete, processed {} user queues ===", keys.size());
    }

    private void processUserQueue(String pendingKey) {
        // Extract userId from key pattern: "user:{id}:pending_notifs"
        String[] parts = pendingKey.split(":");
        if (parts.length < 3) {
            log.warn("Unexpected key format, skipping: {}", pendingKey);
            return;
        }
        String userId = parts[1];
        List<String> messages = redis.opsForList().range(pendingKey, 0, -1);
        if (messages == null || messages.isEmpty()) {
            redis.delete(pendingKey);
            return;
        }
        redis.delete(pendingKey);
        int total = messages.size();
        String summary;
        if (total == 1) {
            summary = messages.get(0);
        } else {
            String firstBotName = extractBotName(messages.get(0));
            summary = String.format("Summarized Push Notification: %s and [%d] others interacted with your posts.",
                firstBotName, total - 1);
        }

        log.info("Summarized Push Notification for user {}: {}", userId, summary);
    }

    private String extractBotName(String message) {
        if (message.startsWith("Bot ")) {
            int endIdx = message.indexOf(" replied");
            if (endIdx > 4) {
                return message.substring(0, endIdx); // returns "Bot X"
            }
        }
        return "Bot";
    }
}
