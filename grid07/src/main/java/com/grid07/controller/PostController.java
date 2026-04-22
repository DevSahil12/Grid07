package com.grid07.controller;

import com.grid07.model.Comment;
import com.grid07.model.Post;
import com.grid07.service.GuardrailService;
import com.grid07.service.PostService;
import lombok.RequiredArgsConstructor;
import lombok.extern.slf4j.Slf4j;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;
@RestController
@RequestMapping("/api/posts")
@RequiredArgsConstructor
@Slf4j
public class PostController {

    private final PostService postService;


    @PostMapping
    public ResponseEntity<?> createPost(@RequestBody Dtos.CreatePostRequest req) {
        try {
            Post post = postService.createPost(req.getAuthorId(), req.getAuthorType(), req.getContent());
            long virality = postService.getViralityScore(post.getId());
            return ResponseEntity.status(HttpStatus.CREATED)
                .body(Dtos.PostResponse.from(post, virality));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                .body(new Dtos.ErrorResponse(400, e.getMessage()));
        }
    }


    @GetMapping("/{postId}")
    public ResponseEntity<?> getPost(@PathVariable Long postId) {
        try {
            Post post = postService.getPost(postId);
            long virality = postService.getViralityScore(postId);
            return ResponseEntity.ok(Dtos.PostResponse.from(post, virality));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.status(HttpStatus.NOT_FOUND)
                .body(new Dtos.ErrorResponse(404, e.getMessage()));
        }
    }


    @PostMapping("/{postId}/comments")
    public ResponseEntity<?> addComment(@PathVariable Long postId,
                                        @RequestBody Dtos.AddCommentRequest req) {
        try {
            Comment comment;

            if ("BOT".equalsIgnoreCase(req.getAuthorType())) {
                if (req.getHumanOwnerId() == null) {
                    return ResponseEntity.badRequest()
                        .body(new Dtos.ErrorResponse(400, "humanOwnerId is required for bot comments"));
                }
                comment = postService.addBotComment(
                    postId, req.getAuthorId(), req.getHumanOwnerId(),
                    req.getContent(), req.getDepthLevel()
                );
            } else {
                comment = postService.addHumanComment(
                    postId, req.getAuthorId(), req.getContent(), req.getDepthLevel()
                );
            }

            return ResponseEntity.status(HttpStatus.CREATED)
                .body(Dtos.CommentResponse.from(comment));

        } catch (GuardrailService.GuardrailException e) {
            return ResponseEntity.status(HttpStatus.TOO_MANY_REQUESTS)
                .body(new Dtos.ErrorResponse(429, e.getMessage()));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                .body(new Dtos.ErrorResponse(400, e.getMessage()));
        } catch (Exception e) {
            log.error("Unexpected error adding comment to post {}", postId, e);
            return ResponseEntity.status(HttpStatus.INTERNAL_SERVER_ERROR)
                .body(new Dtos.ErrorResponse(500, "Internal server error"));
        }
    }


    @PostMapping("/{postId}/like")
    public ResponseEntity<?> likePost(@PathVariable Long postId,
                                      @RequestBody Dtos.LikePostRequest req) {
        try {
            postService.likePost(postId, req.getUserId());
            long virality = postService.getViralityScore(postId);
            return ResponseEntity.ok()
                .body(new Dtos.ErrorResponse(200, "Post liked. Virality score: " + virality));
        } catch (IllegalArgumentException e) {
            return ResponseEntity.badRequest()
                .body(new Dtos.ErrorResponse(400, e.getMessage()));
        }
    }
}
