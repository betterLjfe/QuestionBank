package dev.questionbank.service;

import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.questionbank.api.ApiError;
import dev.questionbank.persistence.Store;
import dev.questionbank.support.Json;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@Service
public class ScenarioService {
    private final Store store;

    public ScenarioService(Store store) {
        this.store = store;
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        return create(body, null, false);
    }

    @Transactional
    public Map<String, Object> createImported(Map<String, Object> body, String batchId) {
        return create(body, batchId, true);
    }

    private Map<String, Object> create(Map<String, Object> body, String batchId, boolean validateMedia) {
        String certificationId = required(body, "certificationId");
        String title = required(body, "title");
        String kind = required(body, "kind");
        if (!List.of("case_study", "series").contains(kind))
            throw new ApiError(422, "Loại Scenario không hợp lệ.");
        store.get("certifications", certificationId);
        List<Object> mediaIds = Json.list(body.getOrDefault("mediaIds", List.of()));
        if (validateMedia)
            for (Object mediaId : mediaIds)
                store.get("media_assets", str(mediaId));
        Map<String, Object> content = obj(body.get("content"));
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        store.insert("scenarios",
                map("id", id, "certification_id", certificationId, "title", title, "kind", kind, "content_json",
                        write(content), "navigation_policy_json", write(map("allowBackNavigation", true)),
                        "media_ids_json", write(mediaIds), "content_hash", Json.hash(content),
                        "lock_version", 0, "archived", false,
                        "created_at", now, "updated_at", now, "import_batch_id", batchId));
        store.audit("CREATE", "scenario", id, body);
        return store.get("scenarios", id);
    }

    private String required(Map<String, Object> body, String key) {
        String value = str(body.get(key));
        if (value.isBlank())
            throw new ApiError(422, "Thiếu trường " + key + ".");
        return value;
    }
}
