package dev.questionbank.api;

import dev.questionbank.auth.LearnerAuthService;
import dev.questionbank.service.LearningService;
import java.util.Map;
import org.springframework.web.bind.annotation.*;
import static dev.questionbank.support.Json.map;

@RestController
@RequestMapping("/api/v1/learning")
public class LearningController {
    private final LearnerAuthService auth;
    private final LearningService learning;

    public LearningController(LearnerAuthService auth, LearningService learning) {
        this.auth = auth;
        this.learning = learning;
    }

    @PostMapping("/register")
    public Object register(@RequestBody Map<String, Object> body) {
        return auth.authenticate(body, true);
    }

    @PostMapping("/login")
    public Object login(@RequestBody Map<String, Object> body) {
        return auth.authenticate(body, false);
    }

    @PostMapping("/logout")
    public Object logout(@RequestHeader(value = "Authorization", required = false) String token) {
        auth.logout(token);
        return map("ok", true);
    }

    @GetMapping("/progress")
    public Object progress(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestParam(defaultValue = "") String certificationId, @RequestParam(defaultValue = "") String topicId) {
        return learning.progress(auth.user(token), certificationId, topicId);
    }

    @GetMapping("/topics")
    public Object topics(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestParam String certificationId) {
        auth.user(token);
        return map("items", learning.topics(certificationId));
    }

    @GetMapping("/questions")
    public Object questions(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestParam(defaultValue = "") String certificationId, @RequestParam(defaultValue = "") String topicId,
            @RequestParam(defaultValue = "false") boolean review, @RequestParam(defaultValue = "1") int page) {
        return learning.catalog(auth.user(token), certificationId, topicId, review, page);
    }

    @GetMapping("/sessions")
    public Object sessions(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestParam(defaultValue = "1") int page) {
        return map("items", learning.sessions(auth.user(token), page));
    }

    @PostMapping("/sessions")
    public Object start(@RequestHeader(value = "Authorization", required = false) String token,
            @RequestBody Map<String, Object> body) {
        return learning.start(auth.user(token), body);
    }

    @GetMapping("/sessions/{id}")
    public Object session(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String id) {
        return learning.session(auth.user(token), id);
    }

    @PatchMapping("/sessions/{id}")
    public Object update(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String id, @RequestBody Map<String, Object> body) {
        return learning.update(auth.user(token), id, body);
    }

    @GetMapping("/sessions/{id}/questions/{questionId}")
    public Object question(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String id, @PathVariable String questionId) {
        return learning.question(auth.user(token), id, questionId);
    }

    @PostMapping("/sessions/{id}/answers")
    public Object answer(@RequestHeader(value = "Authorization", required = false) String token,
            @PathVariable String id, @RequestBody Map<String, Object> body) {
        return learning.answer(auth.user(token), id, body);
    }
}
