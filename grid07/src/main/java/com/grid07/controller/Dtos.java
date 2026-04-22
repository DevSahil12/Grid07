package com.grid07.controller;

import com.grid07.model.Post;
import lombok.Data;

public class Dtos {

    // ── Request DTOs ──────────────────────────────────────────

    @Data
    public static class CreatePostRequest {
        private Long authorId;
        private Post.AuthorType authorType;  // USER or BOT
        private String content;
    }

    @Data
    public static class AddCommentRequest {
        private Long authorId;
        /** USER or BOT */
        private String authorType;
        private String content;
        /** Depth level in thread (1 = root reply to post) */
        private int depthLevel;
        /**
         * Required when authorType=BOT: the ID of the human who owns the post.
         * Used to enforce the 10-minute bot↔human cooldown.
         */
        private Long humanOwnerId;
    }

    @Data
    public static class LikePostRequest {
        private Long userId;
    }

    @Data
    public static class PostResponse {
        private Long id;
        private Long authorId;
        private String authorType;
        private String content;
        private String createdAt;
        private Long viralityScore;

        public static PostResponse from(com.grid07.model.Post post, Long viralityScore) {
            PostResponse r = new PostResponse();
            r.id = post.getId();
            r.authorId = post.getAuthorId();
            r.authorType = post.getAuthorType().name();
            r.content = post.getContent();
            r.createdAt = post.getCreatedAt() != null ? post.getCreatedAt().toString() : null;
            r.viralityScore = viralityScore;
            return r;
        }
    }

    @Data
    public static class CommentResponse {
        private Long id;
        private Long postId;
        private Long authorId;
        private String authorType;
        private String content;
        private int depthLevel;
        private String createdAt;

        public static CommentResponse from(com.grid07.model.Comment comment) {
            CommentResponse r = new CommentResponse();
            r.id = comment.getId();
            r.postId = comment.getPostId();
            r.authorId = comment.getAuthorId();
            r.authorType = comment.getAuthorType().name();
            r.content = comment.getContent();
            r.depthLevel = comment.getDepthLevel();
            r.createdAt = comment.getCreatedAt() != null ? comment.getCreatedAt().toString() : null;
            return r;
        }
    }

    @Data
    public static class ErrorResponse {
        private int status;
        private String message;

        public ErrorResponse(int status, String message) {
            this.status = status;
            this.message = message;
        }
    }
}
