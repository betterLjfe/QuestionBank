package dev.questionbank.api;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.http.ResponseEntity;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PatchMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.questionbank.persistence.Store;
import dev.questionbank.service.ScenarioService;
import dev.questionbank.support.Json;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@RestController
@RequestMapping("/api/v1/scenarios")
public class ScenarioController {
    private final Store store;
    private final ScenarioService scenarioService;

    public ScenarioController(Store store, ScenarioService scenarioService) {
        this.store = store;
        this.scenarioService = scenarioService;
    }

    @GetMapping
    public Map<String, Object> list(@RequestParam String certificationId) {
        return map("items",
                store.rows(
                        "SELECT * FROM scenarios WHERE certification_id=? AND archived=FALSE ORDER BY updated_at DESC",
                        certificationId));
    }

    @PostMapping
    public ResponseEntity<?> create(@RequestBody Map<String, Object> body) {
        return ResponseEntity.status(201).body(scenarioService.create(body));
    }

    @PatchMapping("/{id}")
    public ResponseEntity<?> update(@PathVariable String id, @RequestBody Map<String, Object> body) {
        var current = store.get("scenarios", id);
        String title = body.containsKey("title") ? required(body, "title") : str(current.get("title"));
        String kind = body.containsKey("kind") ? required(body, "kind") : str(current.get("kind"));
        if (!List.of("case_study", "series").contains(kind))
            throw new ApiError(422, "Loại Scenario không hợp lệ.");
        Map<String, Object> content = body.containsKey("content")
                ? obj(body.get("content"))
                : obj(current.get("content"));
        List<Object> mediaIds = Json.list(body.getOrDefault("mediaIds", current.get("mediaIds")));
        for (Object mediaId : mediaIds)
            store.get("media_assets", str(mediaId));
        String now = Instant.now().toString();
        store.update("scenarios", id, map(
                "title", title,
                "kind", kind,
                "content_json", write(content),
                "media_ids_json", write(mediaIds),
                "content_hash", Json.hash(content),
                "updated_at", now));
        store.audit("UPDATE", "scenario", id, body);
        return ResponseEntity.ok(store.get("scenarios", id));
    }

    @DeleteMapping("/{id}")
    @Transactional
    public ResponseEntity<?> delete(@PathVariable String id) {
        var scenario = store.get("scenarios", id);
        var childQuestions = store.rows(
                "SELECT id FROM questions WHERE scenario_id=? AND deleted_at IS NULL",
                id);
        String now = Instant.now().toString();
        for (var question : childQuestions) {
            store.update("questions", str(question.get("id")),
                    map("deleted_at", now, "status", "Archived", "updated_at", now));
        }
        store.update("scenarios", id, map("archived", true, "updated_at", now));
        store.audit("DELETE", "scenario", id,
                map("deletedQuestionIds", childQuestions.stream().map(question -> question.get("id")).toList(),
                        "certificationId", scenario.get("certificationId")));
        return ResponseEntity.ok(map("id", id, "deleted", true, "deletedQuestions", childQuestions.size()));
    }

    private String required(Map<String, Object> body, String key) {
        String value = str(body.get(key));
        if (value.isBlank())
            throw new ApiError(422, "Thiếu trường " + key + ".");
        return value;
    }
}
