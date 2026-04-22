package com.grid07.service;

import com.grid07.model.*;
import com.grid07.repository.*;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Core service for posts, comments, and likes.
 *
 * Data integrity contract:
 *   Redis guardrails act as gatekeepers BEFORE any DB write.
 *   If the DB write fails after a guardrail slot was acquired,
 *   we roll back the Redis counter so the two stay in sync.
 */
@Service
@RequiredArgsConstructor
@Slf4j
public class PostService {

    private final PostRepository postRepository;
    private final CommentRepository commentRepository;
    private final PostLikeRepository postLikeRepository;
    private final UserRepository userRepository;
    private final BotRepository botRepository;
    private final GuardrailService guardrailService;
    private final ViralityService viralityService;
    private final NotificationService notificationService;

    // ──────────────────────────────────────────────
    // POST CREATION
    // ──────────────────────────────────────────────

    @Transactional
    public Post createPost(Long authorId, Post.AuthorType authorType, String content) {
        // Validate author exists
        if (authorType == Post.AuthorType.USER) {
            userRepository.findById(authorId)
                .orElseThrow(() -> new IllegalArgumentException("User not found: " + authorId));
        } else {
            botRepository.findById(authorId)
                .orElseThrow(() -> new IllegalArgumentException("Bot not found: " + authorId));
        }

        Post post = Post.builder()
            .authorId(authorId)
            .authorType(authorType)
            .content(content)
            .build();

        return postRepository.save(post);
    }

    // ──────────────────────────────────────────────
    // COMMENT CREATION
    // ──────────────────────────────────────────────

    /**
     * Adds a human comment to a post.
     * Updates virality score (+50) after DB commit.
     */
    @Transactional
    public Comment addHumanComment(Long postId, Long userId, String content, int depthLevel) {
        // Validate post and user exist
        Post post = postRepository.findById(postId)
            .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
        userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        Comment comment = Comment.builder()
            .postId(postId)
            .authorId(userId)
            .authorType(Comment.AuthorType.USER)
            .content(content)
            .depthLevel(depthLevel)
            .build();

        Comment saved = commentRepository.save(comment);

        // Update virality — done after DB save to ensure consistency
        viralityService.recordHumanComment(postId);

        return saved;
    }

    /**
     * Adds a bot comment to a post.
     *
     * Thread-safety strategy (for the 200-concurrent-request test):
     *   1. Acquire a bot slot atomically via Redis INCR.
     *   2. Only if Redis allows it, write to PostgreSQL inside a transaction.
     *   3. If the DB write throws, release the Redis slot in the catch block.
     *
     * This means the Redis counter is ALWAYS the source of truth for the cap,
     * and the DB never exceeds what Redis permitted.
     */
    public Comment addBotComment(Long postId, Long botId, Long humanOwnerId, String content, int depthLevel) {
        // Fetch entities before the guardrail check (no side effects yet)
        Post post = postRepository.findById(postId)
            .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
        Bot bot = botRepository.findById(botId)
            .orElseThrow(() -> new IllegalArgumentException("Bot not found: " + botId));
        User humanOwner = userRepository.findById(humanOwnerId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + humanOwnerId));

        // Step 1: Check all Redis guardrails and atomically reserve a slot.
        // GuardrailException is thrown here (not inside a @Transactional) so
        // no DB transaction has been opened yet — nothing to roll back.
        guardrailService.checkAndAcquireBotSlot(postId, botId, humanOwnerId, depthLevel);

        // Step 2: Write to DB. If this fails, we must release the Redis slot.
        try {
            Comment saved = persistBotComment(postId, botId, content, depthLevel);

            // Step 3: Update virality and trigger notifications (post-DB, best-effort)
            viralityService.recordBotReply(postId);
            notificationService.handleBotInteraction(humanOwnerId, bot.getName(), postId);

            return saved;
        } catch (Exception e) {
            // DB write failed — roll back the Redis slot so the count stays accurate
            log.error("DB write failed after Redis guardrail passed. Rolling back Redis slot. post={} bot={}", postId, botId, e);
            guardrailService.releaseBotSlot(postId, botId, humanOwnerId);
            throw new RuntimeException("Failed to save bot comment: " + e.getMessage(), e);
        }
    }

    @Transactional
    protected Comment persistBotComment(Long postId, Long botId, String content, int depthLevel) {
        Comment comment = Comment.builder()
            .postId(postId)
            .authorId(botId)
            .authorType(Comment.AuthorType.BOT)
            .content(content)
            .depthLevel(depthLevel)
            .build();
        return commentRepository.save(comment);
    }

    // ──────────────────────────────────────────────
    // LIKES
    // ──────────────────────────────────────────────

    /**
     * Adds a human like to a post. Idempotent — silently ignores duplicate likes.
     * Updates virality score (+20) on a new like.
     */
    @Transactional
    public void likePost(Long postId, Long userId) {
        postRepository.findById(postId)
            .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
        userRepository.findById(userId)
            .orElseThrow(() -> new IllegalArgumentException("User not found: " + userId));

        if (postLikeRepository.existsByPostIdAndUserId(postId, userId)) {
            log.debug("Duplicate like ignored: post={} user={}", postId, userId);
            return;
        }

        PostLike like = PostLike.builder()
            .postId(postId)
            .userId(userId)
            .build();
        postLikeRepository.save(like);

        // Update virality for a genuine new like
        viralityService.recordHumanLike(postId);
    }

    // ──────────────────────────────────────────────
    // READS
    // ──────────────────────────────────────────────

    public Post getPost(Long postId) {
        return postRepository.findById(postId)
            .orElseThrow(() -> new IllegalArgumentException("Post not found: " + postId));
    }

    public long getViralityScore(Long postId) {
        return viralityService.getScore(postId);
    }
}
