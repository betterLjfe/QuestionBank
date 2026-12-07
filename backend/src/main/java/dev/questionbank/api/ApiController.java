package dev.questionbank.api;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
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
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

import dev.questionbank.persistence.Store;
import dev.questionbank.service.CertificationCatalog;
import dev.questionbank.service.QuestionService;
import dev.questionbank.service.QuestionValidator;
import dev.questionbank.support.Json;
import static dev.questionbank.support.Json.hash;
import static dev.questionbank.support.Json.list;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@RestController
@RequestMapping("/api/v1")
public class ApiController {
    private final Store store;
    private final CertificationCatalog catalog;
    private final QuestionService questionService;
    private final dev.questionbank.service.NoteImageStorage noteImages;
    private final QuestionValidator validator = new QuestionValidator();

    public ApiController(Store store, CertificationCatalog catalog, QuestionService questionService, dev.questionbank.service.NoteImageStorage noteImages) {
        this.store = store;
        this.catalog = catalog;
        this.questionService = questionService;
        this.noteImages = noteImages;
    }

    @GetMapping("/health")
    public Map<String, Object> health() {
        return map("status", "ok", "database", "ok", "time", Instant.now().toString());
    }

    @GetMapping("/dashboard")
    public Map<String, Object> dashboard() {
        return map("certifications", store.count("select count(*) from certifications"), "questions",
                store.count("select count(*) from questions where deleted_at is null"), "drafts",
                store.count("select count(*) from questions where status='Draft' and deleted_at is null"),
                "pendingReview",
                store.count("select count(*) from questions where status='Pending Review' and deleted_at is null"));
    }

    @GetMapping("/certifications")
    public Map<String, Object> certifications() {
        return collection(store.rows("select * from certifications order by name"));
    }

    @GetMapping("/certification-catalog")
    public Map<String, Object> certificationCatalog() {
        return map("items", catalog.items());
    }

    @PostMapping("/certifications")
    public ResponseEntity<?> createCertification(@RequestBody Map<String, Object> body) {
        String provider = required(body, "provider"), code = required(body, "code"), name = required(body, "name"),
                version = required(body, "version"), id = UUID.randomUUID().toString(), now = Instant.now().toString();
        if (!catalog.contains(provider, code, name))
            throw new ApiError(422, "Hãy chọn nhà cung cấp, mã và tên từ danh mục.");
        store.insert("certifications",
                map("id", id, "provider", provider, "code", code, "name", name, "description",
                        str(body.get("description")), "version", version, "categories_json",
                        write(list(body.get("categories"))), "active", true, "created_at", now, "updated_at", now));
        store.audit("CREATE", "certification", id, body);
        return ResponseEntity.status(201).body(store.get("certifications", id));
    }

    @DeleteMapping("/certifications/{id}")
    @Transactional
    public ResponseEntity<?> deleteCertification(@PathVariable String id) {
        var certification = store.get("certifications", id);
        long questions = store.count(
                "SELECT COUNT(*) FROM questions WHERE certification_id=? AND deleted_at IS NULL",
                id);
        if (questions > 0) {
            throw new ApiError(409, "Không thể xóa chứng chỉ khi còn " + questions + " câu hỏi.");
        }

        store.executeUpdate(
                "DELETE FROM answer_history WHERE session_id IN (SELECT id FROM practice_sessions WHERE certification_id=?) OR question_id IN (SELECT id FROM questions WHERE certification_id=?)",
                id, id);
        store.executeUpdate(
                "DELETE FROM question_progress WHERE question_id IN (SELECT id FROM questions WHERE certification_id=?)",
                id);
        store.executeUpdate("DELETE FROM practice_sessions WHERE certification_id=?", id);
        store.executeUpdate(
                "DELETE FROM question_topics WHERE question_id IN (SELECT id FROM questions WHERE certification_id=?)",
                id);
        var removedImages = store.rows("SELECT i.file_path FROM question_note_images i JOIN question_notes n ON n.id=i.note_id JOIN questions q ON q.id=n.question_id WHERE q.certification_id=?", id);
        store.executeUpdate("DELETE FROM questions WHERE certification_id=?", id);
        removedImages.forEach(image -> noteImages.deleteAfterCommit(str(image.get("filePath"))));
        store.executeUpdate("DELETE FROM scenarios WHERE certification_id=?", id);
        store.executeUpdate("UPDATE topics SET parent_id=NULL WHERE certification_id=?", id);
        store.executeUpdate("DELETE FROM topics WHERE certification_id=?", id);
        store.executeUpdate(
                "DELETE FROM import_batch_items WHERE batch_id IN (SELECT id FROM import_batches WHERE certification_id=?)",
                id);
        store.executeUpdate("DELETE FROM import_batches WHERE certification_id=?", id);
        store.delete("certifications", id);
        store.audit("DELETE", "certification", id, map(
                "provider", certification.get("provider"),
                "code", certification.get("code"),
                "name", certification.get("name")));
        return ResponseEntity.ok(map("id", id, "deleted", true));
    }

    @GetMapping("/questions")
    public Map<String, Object> questions(@RequestParam(required = false) String certificationId,
            @RequestParam(required = false) String status, @RequestParam(defaultValue = "1") int page,
            @RequestParam(defaultValue = "25") int pageSize) {
        page = Math.max(1, page);
        pageSize = Math.min(100, Math.max(1, pageSize));
        String sql = "select * from questions where deleted_at is null";
        List<Object> args = new ArrayList<>();
        if (certificationId != null) {
            sql += " and certification_id=?";
            args.add(certificationId);
        }
        if (status != null) {
            sql += " and status=?";
            args.add(status);
        }
        long total = store.count("select count(*) from (" + sql + ")", args.toArray());
        sql += " order by updated_at desc, id limit ? offset ?";
        args.add(pageSize);
        args.add((page - 1) * pageSize);
        return map("items", store.rows(sql, args.toArray()), "page", page, "pageSize", pageSize, "total", total);
    }

    @GetMapping("/questions/{id}")
    public ResponseEntity<?> question(@PathVariable String id) {
        var q = store.get("questions", id);
        return ResponseEntity.ok().eTag(etag(q)).body(q);
    }

    @PostMapping("/questions")
    public ResponseEntity<?> createQuestion(@RequestBody Map<String, Object> body) {
        var question = questionService.create(body);
        return ResponseEntity.status(201).eTag("\"0\"").body(question);
    }

    @PatchMapping("/questions/{id}")
    public ResponseEntity<?> updateQuestion(@PathVariable String id,
            @RequestHeader(value = "If-Match", required = false) String ifMatch,
            @RequestBody Map<String, Object> body) {
        var current = store.get("questions", id);
        long version = version(ifMatch, current);
        Map<String, Object> content = content(body);
        String type = value(body, "type", str(current.get("type")));
        String scenarioId = body.containsKey("scenarioId") ? str(body.get("scenarioId"))
                : str(current.get("scenarioId"));
        Integer position = body.containsKey("position")
                ? (body.get("position") instanceof Number n ? n.intValue() : null)
                : (current.get("position") instanceof Number n ? n.intValue() : null);
        if (!scenarioId.isBlank()) {
            var scenario = store.get("scenarios", scenarioId);
            if (!current.get("certificationId").equals(scenario.get("certificationId")))
                throw new ApiError(422, "Scenario không thuộc chứng chỉ này.");
            if (position == null || position < 0)
                throw new ApiError(422, "Câu hỏi trong Scenario cần thứ tự không âm.");
        } else if (position != null) {
            throw new ApiError(422, "Thứ tự chỉ áp dụng cho câu hỏi trong Scenario.");
        }
        List<Map<String, Object>> issues = validator.validate(map("type", type, "content", content, "source",
                obj(body.getOrDefault("source", current.get("source")))));
        List<String> currentMediaIds = list(current.get("mediaIds")).stream().map(Json::str).toList();
        List<String> updatedMediaIds = body.containsKey("mediaIds") ? mediaIds(body) : currentMediaIds;
        Map<String, Object> changes = map("type", type, "difficulty",
                value(body, "difficulty", str(current.get("difficulty"))), "language",
                value(body, "language", str(current.get("language"))), "content_json", write(content), "source_json",
                write(obj(body.getOrDefault("source", current.get("source")))), "tags_json",
                write(list(body.getOrDefault("tags", current.get("tags")))), "media_ids_json", write(updatedMediaIds),
                "scenario_id", scenarioId.isBlank() ? null : scenarioId, "position", position,
                "validation_json", write(issues),
                "content_hash", hash(content), "error_count", errors(issues), "warning_count", warnings(issues),
                "search_text", QuestionValidator.text(content.get("stem")), "status",
                "Approved".equals(current.get("status")) ? "Draft" : current.get("status"), "updated_at",
                Instant.now().toString());
        if (!store.updateLocked("questions", id, version, changes))
            throw new ApiError(412, "Bản ghi đã được thay đổi; hãy tải lại.");
        store.audit("UPDATE", "question", id, body);
        var out = store.get("questions", id);
        return ResponseEntity.ok().eTag(etag(out)).body(out);
    }

    @DeleteMapping("/certifications/{id}/questions")
    @Transactional
    public ResponseEntity<?> deleteAllQuestions(@PathVariable String id) {
        store.get("certifications", id);
        String now = Instant.now().toString();
        int deleted = store.executeUpdate(
                "UPDATE questions SET deleted_at=?,status='Archived',scenario_id=NULL,position=NULL,updated_at=?,lock_version=lock_version+1 WHERE certification_id=? AND deleted_at IS NULL",
                now, now, id);
        store.audit("DELETE_ALL_QUESTIONS", "certification", id, map("deletedQuestions", deleted));
        return ResponseEntity.ok(map("deletedQuestions", deleted));
    }

    @DeleteMapping("/questions/{id}")
    public ResponseEntity<?> deleteQuestion(@PathVariable String id) {
        var question = store.get("questions", id);
        String now = Instant.now().toString();
        store.update("questions", id, map(
                "deleted_at", now,
                "status", "Archived",
                "scenario_id", null,
                "position", null,
                "updated_at", now));
        store.audit("DELETE", "question", id, map("scenarioId", question.get("scenarioId")));
        return ResponseEntity.ok(map("id", id, "deleted", true));
    }

    @PostMapping("/questions/{id}/submit")
    public ResponseEntity<?> submit(@PathVariable String id,
            @RequestHeader(value = "If-Match", required = false) String tag) {
        return transition(id, tag, "Pending Review", false);
    }

    @PostMapping("/questions/{id}/approve")
    public ResponseEntity<?> approve(@PathVariable String id,
            @RequestHeader(value = "If-Match", required = false) String tag) {
        return transition(id, tag, "Approved", false);
    }

    @PostMapping("/questions/{id}/reject")
    public ResponseEntity<?> reject(@PathVariable String id,
            @RequestHeader(value = "If-Match", required = false) String tag, @RequestBody Map<String, Object> body) {
        if (str(body.get("reason")).isBlank())
            throw new ApiError(422, "Cần nêu lý do từ chối.");
        return transition(id, tag, "Rejected", true);
    }

    private ResponseEntity<?> transition(String id, String tag, String status, boolean allowIssues) {
        var q = store.get("questions", id);
        if (!allowIssues && ((Number) q.get("errorCount")).intValue() > 0)
            throw new ApiError(422, "Câu hỏi còn lỗi validation.");
        if (!store.updateLocked("questions", id, version(tag, q), map("status", status, "approved_hash",
                "Approved".equals(status) ? q.get("contentHash") : null, "updated_at", Instant.now().toString())))
            throw new ApiError(412, "Bản ghi đã được thay đổi; hãy tải lại.");
        store.audit(status.toUpperCase(Locale.ROOT), "question", id, map());
        var out = store.get("questions", id);
        return ResponseEntity.ok().eTag(etag(out)).body(out);
    }

    @PostMapping("/questions/{id}/clone")
    public ResponseEntity<?> cloneQuestion(@PathVariable String id) {
        var old = store.get("questions", id);
        Map<String, Object> body = map("certificationId", old.get("certificationId"), "type", old.get("type"),
                "difficulty", old.get("difficulty"), "language", old.get("language"), "content", old.get("content"),
                "source", old.get("source"), "tags", old.get("tags"));
        return createQuestion(body);
    }

    private Map<String, Object> content(Map<String, Object> body) {
        Map<String, Object> c = obj(body.get("content"));
        if (c.isEmpty())
            c = map("stem", body.get("stem"), "explanation", body.get("explanation"), "interaction",
                    body.get("interaction"), "answer", body.get("answer"));
        return c;
    }

    private List<String> mediaIds(Map<String, Object> body) {
        List<String> ids = list(body.get("mediaIds")).stream().map(Json::str).distinct().toList();
        for (String id : ids)
            store.get("media_assets", id);
        return ids;
    }

    private Map<String, Object> collection(List<Map<String, Object>> items) {
        return map("items", items, "total", items.size());
    }

    private String required(Map<String, Object> b, String key) {
        String v = str(b.get(key));
        if (v.isBlank())
            throw new ApiError(422, "Thiếu trường " + key + ".");
        return v;
    }

    private String value(Map<String, Object> b, String key, String fallback) {
        String v = str(b.get(key));
        return v.isBlank() ? fallback : v;
    }

    private long version(String tag, Map<String, Object> q) {
        if (tag == null)
            throw new ApiError(428, "Cần header If-Match.");
        try {
            String normalized = tag.trim();
            if (normalized.startsWith("W/")) normalized = normalized.substring(2).trim();
            normalized = normalized.replace("\"", "");
            long requestedVersion = Long.parseLong(normalized);
            long currentVersion = ((Number) q.get("lockVersion")).longValue();
            if (requestedVersion != currentVersion)
                throw new ApiError(412, "Record has changed; reload and try again.");
            return requestedVersion;
        } catch (ApiError e) {
            throw e;
        } catch (Exception e) {
            throw new ApiError(400, "If-Match không hợp lệ.");
        }
    }

    private String etag(Map<String, Object> q) {
        return "\"" + q.get("lockVersion") + "\"";
    }

    private int errors(List<Map<String, Object>> i) {
        return (int) i.stream().filter(x -> "error".equals(x.get("severity"))).count();
    }

    private int warnings(List<Map<String, Object>> i) {
        return (int) i.stream().filter(x -> "warning".equals(x.get("severity"))).count();
    }
}
