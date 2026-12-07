package dev.questionbank.service;

import java.time.Instant;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.questionbank.api.ApiError;
import dev.questionbank.persistence.Store;
import dev.questionbank.support.Json;
import static dev.questionbank.support.Json.list;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@Service
public class QuestionService {
    private static final Pattern MEDIA_REFERENCE = Pattern.compile("media://([A-Za-z0-9-]+)");
    private final Store store;
    private final QuestionValidator validator = new QuestionValidator();

    public QuestionService(Store store) {
        this.store = store;
    }

    @Transactional
    public Map<String, Object> create(Map<String, Object> body) {
        return create(body, null, null, false);
    }

    @Transactional
    public Map<String, Object> createImported(Map<String, Object> body, String batchId, String externalId) {
        return create(body, batchId, externalId, true);
    }

    public Map<String, Object> createImportedDraft(Map<String, Object> body, String batchId, String externalId) {
        return create(body, batchId, externalId, false);
    }

    public List<Map<String, Object>> validateForImport(Map<String, Object> body) {
        return validateForImport(body, null);
    }

    public List<Map<String, Object>> validateForImport(Map<String, Object> body, String verifiedCertificationId) {
        Map<String, Object> content = content(body);
        String type = str(body.get("type"));
        String certificationId = str(body.get("certificationId"));
        String scenarioId = str(body.get("scenarioId"));
        Integer position = body.get("position") instanceof Number n ? n.intValue() : null;
        List<Map<String, Object>> issues = validator.validate(
                map("type", type, "content", content, "source", obj(body.get("source"))));

        if (certificationId.isBlank()
                || (verifiedCertificationId == null
                        ? store.count("SELECT COUNT(*) FROM certifications WHERE id=?", certificationId) == 0
                        : !verifiedCertificationId.equals(certificationId)))
            QuestionValidator.issue(issues, "INVALID_CERTIFICATION", "error", "certificationId",
                    "Certification không tồn tại.");
        if (!scenarioId.isBlank()) {
            var scenario = store.rows("SELECT certification_id FROM scenarios WHERE id=? AND archived=FALSE",
                    scenarioId);
            if (scenario.isEmpty())
                QuestionValidator.issue(issues, "INVALID_SCENARIO", "error", "scenarioId",
                        "Scenario không tồn tại hoặc đã bị lưu trữ.");
            else if (!certificationId.equals(scenario.getFirst().get("certificationId")))
                QuestionValidator.issue(issues, "INVALID_SCENARIO", "error", "scenarioId",
                        "Scenario không thuộc certification này.");
            if (position == null || position < 0)
                QuestionValidator.issue(issues, "INVALID_POSITION", "error", "position",
                        "Câu hỏi trong Scenario cần thứ tự không âm.");
        } else if (body.get("position") != null) {
            QuestionValidator.issue(issues, "INVALID_POSITION", "error", "position",
                    "Thứ tự chỉ áp dụng cho câu hỏi trong Scenario.");
        }

        Set<String> mediaIds = new HashSet<>(list(body.get("mediaIds")).stream().map(Json::str).toList());
        for (String mediaId : mediaIds) {
            if (store.count("SELECT COUNT(*) FROM media_assets WHERE id=?", mediaId) == 0)
                QuestionValidator.issue(issues, "MISSING_MEDIA", "error", "mediaIds",
                        "Không tìm thấy media ID: " + mediaId);
        }
        Matcher references = MEDIA_REFERENCE.matcher(Json.write(content));
        while (references.find()) {
            String mediaId = references.group(1);
            if (!mediaIds.contains(mediaId))
                QuestionValidator.issue(issues, "MISSING_MEDIA_REFERENCE", "error", "content",
                        "Media reference chưa được khai báo trong mediaIds: " + mediaId);
        }
        String hotspotMediaId = str(obj(obj(content.get("interaction")).get("mediaVersionId")).get("id"));
        if (hotspotMediaId.isBlank())
            hotspotMediaId = str(obj(content.get("interaction")).get("mediaVersionId"));
        if (!hotspotMediaId.isBlank() && !mediaIds.contains(hotspotMediaId))
            QuestionValidator.issue(issues, "MISSING_MEDIA_REFERENCE", "error",
                    "content.interaction.mediaVersionId", "Ảnh hotspot cần có trong mediaIds.");
        return issues;
    }

    private Map<String, Object> create(Map<String, Object> body, String batchId, String externalId,
            boolean rejectErrors) {
        String certificationId = required(body, "certificationId");
        store.get("certifications", certificationId);
        String id = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        String scenarioId = str(body.get("scenarioId"));
        Integer position = body.get("position") instanceof Number n ? n.intValue() : null;
        if (!scenarioId.isBlank()) {
            var scenario = store.get("scenarios", scenarioId);
            if (!certificationId.equals(scenario.get("certificationId")))
                throw new ApiError(422, "Scenario không thuộc chứng chỉ này.");
            if (position == null || position < 0)
                throw new ApiError(422, "Câu hỏi trong Scenario cần thứ tự không âm.");
        } else if (position != null) {
            throw new ApiError(422, "Thứ tự chỉ áp dụng cho câu hỏi trong Scenario.");
        }

        Map<String, Object> content = content(body);
        String type = required(body, "type");
        List<Map<String, Object>> issues = validator
                .validate(map("type", type, "content", content, "source", obj(body.get("source"))));
        if (batchId != null && !rejectErrors)
            issues = validateForImport(body, certificationId);
        if (rejectErrors && issues.stream().anyMatch(issue -> "error".equals(issue.get("severity"))))
            throw new ApiError(422, "Câu hỏi không hợp lệ: " + issues.stream()
                    .filter(issue -> "error".equals(issue.get("severity")))
                    .map(issue -> str(issue.get("message"))).findFirst().orElse("Kiểm tra lại dữ liệu."));
        List<String> mediaIds = batchId != null && !rejectErrors
                ? list(body.get("mediaIds")).stream().map(Json::str).distinct().toList()
                : mediaIds(body);
        store.insert("questions", map("id", id, "certification_id", certificationId, "type", type,
                "difficulty", value(body, "difficulty", "medium"), "language", value(body, "language", "vi"), "status",
                "Draft", "scenario_id", scenarioId.isBlank() ? null : scenarioId, "position", position,
                "schema_version", 1, "content_json", write(content), "source_key",
                batchId == null ? null : "json-import-v1",
                "external_id", externalId == null || externalId.isBlank() ? null : externalId,
                "source_json", write(obj(body.get("source"))), "tags_json", write(list(body.get("tags"))),
                "media_ids_json", write(mediaIds), "validation_json", write(issues), "content_hash",
                Json.hash(content), "error_count", errors(issues), "warning_count", warnings(issues),
                "missing_media_count", 0, "duplicate_count", 0,
                "search_text", QuestionValidator.text(content.get("stem")), "lock_version", 0,
                "deleted_at", null, "created_at", now, "updated_at", now, "import_batch_id", batchId));
        store.audit("CREATE", "question", id, body);
        return store.get("questions", id);
    }

    private Map<String, Object> content(Map<String, Object> body) {
        Map<String, Object> content = obj(body.get("content"));
        if (content.isEmpty())
            content = map("stem", body.get("stem"), "explanation", body.get("explanation"), "interaction",
                    body.get("interaction"), "answer", body.get("answer"));
        return content;
    }

    private List<String> mediaIds(Map<String, Object> body) {
        List<String> ids = list(body.get("mediaIds")).stream().map(Json::str).distinct().toList();
        for (String id : ids)
            store.get("media_assets", id);
        return ids;
    }

    private String required(Map<String, Object> body, String key) {
        String value = str(body.get(key));
        if (value.isBlank())
            throw new ApiError(422, "Thiếu trường " + key + ".");
        return value;
    }

    private String value(Map<String, Object> body, String key, String fallback) {
        String value = str(body.get(key));
        return value.isBlank() ? fallback : value;
    }

    private int errors(List<Map<String, Object>> issues) {
        return (int) issues.stream().filter(issue -> "error".equals(issue.get("severity"))).count();
    }

    private int warnings(List<Map<String, Object>> issues) {
        return (int) issues.stream().filter(issue -> "warning".equals(issue.get("severity"))).count();
    }
}
