package com.grid07.controller;

import com.grid07.model.Bot;
import com.grid07.model.User;
import com.grid07.repository.BotRepository;
import com.grid07.repository.UserRepository;
import lombok.Data;
import lombok.RequiredArgsConstructor;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.*;


@RestController
@RequestMapping("/api/users")
@RequiredArgsConstructor
class UserController {

    private final UserRepository userRepository;

    @PostMapping
    public ResponseEntity<User> createUser(@RequestBody CreateUserRequest req) {
        User user = User.builder()
            .username(req.getUsername())
            .isPremium(req.isPremium())
            .build();
        return ResponseEntity.status(HttpStatus.CREATED).body(userRepository.save(user));
    }

    @GetMapping("/{id}")
    public ResponseEntity<User> getUser(@PathVariable Long id) {
        return userRepository.findById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @Data
    static class CreateUserRequest {
        private String username;
        private boolean premium;
    }
}

@RestController
@RequestMapping("/api/bots")
@RequiredArgsConstructor
class BotController {

    private final BotRepository botRepository;

    @PostMapping
    public ResponseEntity<Bot> createBot(@RequestBody CreateBotRequest req) {
        Bot bot = Bot.builder()
            .name(req.getName())
            .personaDescription(req.getPersonaDescription())
            .build();
        return ResponseEntity.status(HttpStatus.CREATED).body(botRepository.save(bot));
    }

    @GetMapping("/{id}")
    public ResponseEntity<Bot> getBot(@PathVariable Long id) {
        return botRepository.findById(id)
            .map(ResponseEntity::ok)
            .orElse(ResponseEntity.notFound().build());
    }

    @Data
    static class CreateBotRequest {
        private String name;
        private String personaDescription;
    }
}
