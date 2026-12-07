package dev.questionbank.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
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
public class QuestionImportService {
    private static final String SOURCE_KEY = "json-import-v1";
    private static final int MAX_QUESTIONS = 10_000;
    private static final int MAX_SCENARIOS = 1_000;
    private static final Pattern MEDIA_REFERENCE = Pattern.compile("media://([A-Za-z0-9-]+)");

    private final Store store;
    private final QuestionService questions;
    private final ScenarioService scenarios;

    public QuestionImportService(Store store, QuestionService questions, ScenarioService scenarios) {
        this.store = store;
        this.questions = questions;
        this.scenarios = scenarios;
    }

    @Transactional
    public Map<String, Object> preview(Map<String, Object> document) {
        Set<String> rootFields = Set.of("schemaVersion", "certificationId", "sourceName", "scenarios", "questions");
        for (String field : document.keySet())
            if (!rootFields.contains(field))
                throw new ApiError(422, "Trường JSON không được hỗ trợ: " + field);
        if (Json.number(document.get("schemaVersion"), -1) != 1)
            throw new ApiError(422, "schemaVersion phải bằng 1.");
        if (!(document.get("certificationId") instanceof String))
            throw new ApiError(422, "certificationId phải là chuỗi.");
        if (document.get("sourceName") != null && !(document.get("sourceName") instanceof String))
            throw new ApiError(422, "sourceName phải là chuỗi.");
        if (document.get("questions") != null && !(document.get("questions") instanceof List<?>))
            throw new ApiError(422, "questions phải là một mảng.");
        if (document.get("scenarios") != null && !(document.get("scenarios") instanceof List<?>))
            throw new ApiError(422, "scenarios phải là một mảng.");
        String certificationId = str(document.get("certificationId"));
        if (certificationId.isBlank())
            throw new ApiError(422, "Cần chọn certificationId.");
        store.get("certifications", certificationId);

        List<Object> scenarioRows = list(document.get("scenarios"));
        List<Object> questionRows = list(document.get("questions"));
        if (questionRows.isEmpty())
            throw new ApiError(422, "JSON cần có ít nhất một câu hỏi.");
        if (questionRows.size() > MAX_QUESTIONS || scenarioRows.size() > MAX_SCENARIOS)
            throw new ApiError(413, "Mỗi lần import tối đa 10.000 câu hỏi và 1.000 scenario.");
        if (Json.write(document).length() > 25_000_000)
            throw new ApiError(413, "JSON import vượt quá giới hạn 25 MB.");

        String batchId = UUID.randomUUID().toString();
        String now = Instant.now().toString();
        String sourceName = str(document.get("sourceName"));
        if (sourceName.isBlank())
            sourceName = "pasted-json";
        if (sourceName.length() > 240)
            sourceName = sourceName.substring(0, 240);
        store.insert("import_batches", map(
                "id", batchId,
                "certification_id", certificationId,
                "source_name", sourceName,
                "source_hash", Json.hash(document),
                "status", "PREVIEWED",
                "total_count", scenarioRows.size() + questionRows.size(),
                "valid_count", 0,
                "invalid_count", 0,
                "duplicate_count", 0,
                "imported_count", 0,
                "created_at", now,
                "completed_at", null));

        Map<String, List<Map<String, Object>>> scenarioIssues = new HashMap<>();
        Map<String, Map<String, Object>> scenarioData = new LinkedHashMap<>();
        Set<String> seenScenarioKeys = new HashSet<>();
        for (int i = 0; i < scenarioRows.size(); i++) {
            Map<String, Object> scenario = obj(scenarioRows.get(i));
            String key = str(scenario.get("key"));
            List<Map<String, Object>> issues = validateScenario(scenario);
            if (key.isBlank())
                addIssue(issues, "MISSING_SCENARIO_KEY", "key", "Cần khai báo key cho Scenario.");
            else if (key.length() > 240)
                addIssue(issues, "SCENARIO_KEY_TOO_LONG", "key", "Scenario key tối đa 240 ký tự.");
            else if (!seenScenarioKeys.add(key))
                addIssue(issues, "DUPLICATE_SCENARIO_KEY", "key", "Scenario key bị trùng trong file.");
            if (!key.isBlank()) {
                scenarioIssues.put(key, issues);
                scenarioData.putIfAbsent(key, scenario);
            }
            saveItem(batchId, "scenario", i + 1, key, scenario,
                    hasErrors(issues) ? "invalid" : "valid", null, issues);
        }

        Set<String> existingContent = new HashSet<>();
        Set<String> existingExternalIds = new HashSet<>();
        for (Map<String, Object> existing : store.rows(
                "SELECT type,content_hash,source_key,external_id FROM questions WHERE certification_id=? AND deleted_at IS NULL",
                certificationId)) {
            existingContent.add(str(existing.get("type")) + ":" + str(existing.get("contentHash")));
            if (!str(existing.get("externalId")).isBlank())
                existingExternalIds.add(str(existing.get("sourceKey")) + ":" + str(existing.get("externalId")));
        }
        Set<String> seenContent = new HashSet<>();
        Set<String> seenExternalIds = new HashSet<>();
        Map<String, Set<Integer>> usedPositions = new HashMap<>();
        for (int i = 0; i < questionRows.size(); i++) {
            Map<String, Object> question = obj(questionRows.get(i));
            String externalId = str(question.get("externalId"));
            String scenarioKey = str(question.get("scenarioKey"));
            String scenarioId = str(question.get("scenarioId"));
            List<Map<String, Object>> issues = new ArrayList<>();
            validateQuestionShape(question, issues);

            if (!scenarioKey.isBlank() && !scenarioId.isBlank())
                addIssue(issues, "AMBIGUOUS_SCENARIO", "scenarioKey",
                        "Chỉ khai báo scenarioKey hoặc scenarioId, không khai báo cả hai.");
            if (!scenarioKey.isBlank()) {
                if (!scenarioData.containsKey(scenarioKey))
                    addIssue(issues, "MISSING_SCENARIO_REFERENCE", "scenarioKey",
                            "Không tìm thấy Scenario key: " + scenarioKey);
                else if (hasErrors(scenarioIssues.getOrDefault(scenarioKey, List.of())))
                    addIssue(issues, "INVALID_SCENARIO_REFERENCE", "scenarioKey",
                            "Scenario được tham chiếu có lỗi validation.");
            }
            if (externalId.length() > 240)
                addIssue(issues, "EXTERNAL_ID_TOO_LONG", "externalId", "externalId tối đa 240 ký tự.");

            Map<String, Object> validationBody = questionBody(question, certificationId, scenarioId);
            if (!scenarioKey.isBlank())
                validationBody.put("position", null);
            issues.addAll(questions.validateForImport(validationBody, certificationId));
            if (!scenarioKey.isBlank()) {
                Integer position = integer(question.get("position"));
                if (position == null || position < 0)
                    addIssue(issues, "INVALID_POSITION", "position",
                            "Câu hỏi trong Scenario cần thứ tự không âm.");
            }

            Map<String, Object> content = obj(question.get("content"));
            String type = str(question.get("type"));
            String contentHash = Json.hash(content);
            String fingerprint = Json.hash(map("type", type, "content", content));
            String externalKey = SOURCE_KEY + ":" + externalId;
            boolean duplicate = !externalId.isBlank()
                    && (existingExternalIds.contains(externalKey) || seenExternalIds.contains(externalKey));
            duplicate |= existingContent.contains(type + ":" + contentHash)
                    || seenContent.contains(type + ":" + contentHash);
            if (!hasErrors(issues) && duplicate)
                QuestionValidator.issue(issues, "DUPLICATE_QUESTION", "warning", "externalId",
                        "Câu hỏi trùng với dữ liệu hiện có hoặc một dòng khác trong file.");

            String positionKey = !scenarioKey.isBlank() ? "key:" + scenarioKey
                    : !scenarioId.isBlank() ? "id:" + scenarioId : "";
            Integer position = integer(question.get("position"));
            if (!hasErrors(issues) && !duplicate && !positionKey.isBlank() && position != null) {
                Set<Integer> positions = usedPositions.computeIfAbsent(positionKey, ignored -> {
                    Set<Integer> existing = new HashSet<>();
                    if (positionKey.startsWith("id:")) {
                        String existingScenarioId = positionKey.substring(3);
                        for (Map<String, Object> positioned : store.rows(
                                "SELECT position FROM questions WHERE scenario_id=? AND deleted_at IS NULL",
                                existingScenarioId)) {
                            Integer existingPosition = integer(positioned.get("position"));
                            if (existingPosition != null)
                                existing.add(existingPosition);
                        }
                    }
                    return existing;
                });
                if (!positions.add(position))
                    addIssue(issues, "DUPLICATE_POSITION", "position",
                            "Thứ tự câu hỏi trong Scenario đã được sử dụng.");
            }

            String status = hasErrors(issues) ? "invalid" : duplicate ? "duplicate" : "valid";
            if (!hasErrors(issues)) {
                seenContent.add(type + ":" + contentHash);
                if (!externalId.isBlank())
                    seenExternalIds.add(externalKey);
            }
            saveItem(batchId, "question", i + 1, externalId, question, status, fingerprint, issues);
        }

        refreshCounts(batchId, "PREVIEWED", null);
        store.audit("PREVIEW", "import_batch", batchId, map("sourceName", sourceName));
        return details(batchId, 1, 100);
    }

    @Transactional
    public Map<String, Object> commit(String batchId) {
        return commit(batchId, false);
    }

    @Transactional
    public Map<String, Object> commit(String batchId, boolean includeInvalid) {
        store.rows("SELECT id FROM import_batches WHERE id=? FOR UPDATE", batchId);
        var batch = store.get("import_batches", batchId);
        String status = str(batch.get("status"));
        if ("COMPLETED".equals(status))
            return details(batchId, 1, 100);
        if (!"PREVIEWED".equals(status) && !"PARTIAL".equals(status))
            throw new ApiError(409, "Batch này không ở trạng thái có thể import.");

        String certificationId = str(batch.get("certificationId"));
        List<Map<String, Object>> items = store.rows(
                "SELECT * FROM import_batch_items WHERE batch_id=? ORDER BY CASE WHEN record_type='scenario' THEN 0 ELSE 1 END,row_index",
                batchId);
        Set<String> draftItems = new HashSet<>();
        if (includeInvalid) {
            for (var item : items) {
                if (!"question".equals(item.get("recordType")) || !"invalid".equals(item.get("status")))
                    continue;
                // Content/answer/media errors may be retained in a Draft. Invalid relational
                // references and malformed import records still cannot be persisted safely.
                Set<String> draftErrors = Set.of("MISSING_CONTENT", "MISSING_OPTIONS", "INVALID_ANSWER",
                        "MISSING_MEDIA", "MISSING_MEDIA_REFERENCE", "INVALID_OPTIONS");
                boolean contentOnly = listIssues(item.get("issues")).stream()
                        .filter(i -> "error".equals(i.get("severity")))
                        .allMatch(i -> draftErrors.contains(str(i.get("code"))));
                if (contentOnly) {
                    draftItems.add(str(item.get("id")));
                    item.put("status", "valid");
                }
            }
        }
        markCommitDuplicates(items, certificationId);
        Set<String> referencedScenarioKeys = new HashSet<>();
        for (Map<String, Object> item : items) {
            if (!"question".equals(item.get("recordType")) || !"valid".equals(item.get("status")))
                continue;
            String key = str(obj(item.get("data")).get("scenarioKey"));
            if (!key.isBlank())
                referencedScenarioKeys.add(key);
        }

        Map<String, String> scenarioIds = new HashMap<>();
        for (Map<String, Object> item : items) {
            if ("scenario".equals(item.get("recordType")) && "imported".equals(item.get("status")))
                scenarioIds.put(str(obj(item.get("data")).get("key")), str(item.get("createdEntityId")));
            if ("scenario".equals(item.get("recordType")) && "skipped".equals(item.get("status"))
                    && referencedScenarioKeys.contains(str(obj(item.get("data")).get("key"))))
                item.put("status", "valid");
        }
        for (Map<String, Object> item : items) {
            if (!"scenario".equals(item.get("recordType")) || !"valid".equals(item.get("status")))
                continue;
            String key = str(obj(item.get("data")).get("key"));
            if (!referencedScenarioKeys.contains(key)) {
                List<Map<String, Object>> issues = new ArrayList<>(listIssues(item.get("issues")));
                addIssue(issues, "SCENARIO_NOT_USED", "key",
                        "Scenario không được câu hỏi hợp lệ nào tham chiếu nên không được tạo.");
                store.update("import_batch_items", str(item.get("id")),
                        map("status", "skipped", "issues_json", write(issues)));
                continue;
            }
            Map<String, Object> scenario = obj(item.get("data"));
            Map<String, Object> body = map(
                    "certificationId", certificationId,
                    "title", scenario.get("title"),
                    "kind", scenario.get("kind"),
                    "content", scenario.get("content"),
                    "mediaIds", scenario.getOrDefault("mediaIds", List.of()));
            Map<String, Object> created = scenarios.createImported(body, batchId);
            String id = str(created.get("id"));
            scenarioIds.put(key, id);
            store.update("import_batch_items", str(item.get("id")),
                    map("status", "imported", "created_entity_id", id));
        }

        for (Map<String, Object> item : items) {
            if (!"question".equals(item.get("recordType")) || !"valid".equals(item.get("status")))
                continue;
            Map<String, Object> row = obj(item.get("data"));
            String scenarioKey = str(row.get("scenarioKey"));
            String scenarioId = str(row.get("scenarioId"));
            if (!scenarioKey.isBlank()) {
                scenarioId = scenarioIds.get(scenarioKey);
                if (scenarioId == null)
                    throw new ApiError(409, "Scenario hợp lệ không được tạo; hãy preview lại batch.");
            }
            Map<String, Object> body = questionBody(row, certificationId, scenarioId);
            Map<String, Object> created = draftItems.contains(str(item.get("id")))
                    ? questions.createImportedDraft(body, batchId, str(row.get("externalId")))
                    : questions.createImported(body, batchId, str(row.get("externalId")));
            store.update("import_batch_items", str(item.get("id")),
                    map("status", "imported", "created_entity_id", created.get("id")));
        }

        String now = Instant.now().toString();
        refreshCounts(batchId, "PARTIAL", now);
        long invalid = store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND status IN ('invalid','duplicate','skipped')",
                batchId);
        String finalStatus = invalid == 0 ? "COMPLETED" : "PARTIAL";
        store.update("import_batches", batchId, map("status", finalStatus, "completed_at", now));
        store.audit("IMPORT", "import_batch", batchId, map("importedCount", store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND record_type='question' AND status='imported'",
                batchId)));
        return details(batchId, 1, 100);
    }

    @Transactional
    public Map<String, Object> delete(String batchId) {
        store.rows("SELECT id FROM import_batches WHERE id=? FOR UPDATE", batchId);
        var batch = store.get("import_batches", batchId);
        if ("DELETED".equals(batch.get("status")))
            return map("id", batchId, "deleted", true);
        String now = Instant.now().toString();
        store.executeUpdate(
                "UPDATE questions SET deleted_at=?,status='Archived',scenario_id=NULL,position=NULL,updated_at=? WHERE import_batch_id=? AND deleted_at IS NULL",
                now, now, batchId);
        var importedScenarios = store.rows(
                "SELECT id FROM scenarios WHERE import_batch_id=? AND archived=FALSE", batchId);
        for (Map<String, Object> scenario : importedScenarios) {
            String scenarioId = str(scenario.get("id"));
            long remaining = store.count(
                    "SELECT COUNT(*) FROM questions WHERE scenario_id=? AND deleted_at IS NULL", scenarioId);
            if (remaining == 0)
                store.update("scenarios", scenarioId, map("archived", true, "updated_at", now));
        }
        store.update("import_batches", batchId, map("status", "DELETED", "completed_at", now));
        store.audit("DELETE", "import_batch", batchId, map());
        return map("id", batchId, "deleted", true);
    }

    public Map<String, Object> details(String batchId, int page, int pageSize) {
        var batch = store.get("import_batches", batchId);
        batch.put("validCount", (int) store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND record_type='question' AND status='valid'",
                batchId));
        page = Math.max(1, page);
        pageSize = Math.min(200, Math.max(1, pageSize));
        long total = store.count("SELECT COUNT(*) FROM import_batch_items WHERE batch_id=?", batchId);
        List<Map<String, Object>> rows = store.rows(
                "SELECT id,record_type,row_index,external_key,status,issues_json FROM import_batch_items WHERE batch_id=? ORDER BY CASE WHEN record_type='scenario' THEN 0 ELSE 1 END,row_index LIMIT ? OFFSET ?",
                batchId, pageSize, (page - 1) * pageSize);
        return map("batch", batch, "items", rows, "page", page, "pageSize", pageSize, "totalItems", total);
    }

    public Map<String, Object> item(String batchId, String itemId) {
        store.get("import_batches", batchId);
        var item = store.get("import_batch_items", itemId);
        if (!batchId.equals(item.get("batchId")))
            throw new ApiError(404, "Không tìm thấy câu hỏi trong batch này.");
        return item;
    }

    @Transactional
    public Map<String, Object> repair(String batchId, String itemId, Map<String, Object> row) {
        store.rows("SELECT id FROM import_batches WHERE id=? FOR UPDATE", batchId);
        var batch = store.get("import_batches", batchId);
        var item = item(batchId, itemId);
        if (!Set.of("PREVIEWED", "PARTIAL").contains(str(batch.get("status")))
                || !"question".equals(item.get("recordType"))
                || "imported".equals(item.get("status")))
            throw new ApiError(409, "Chỉ sửa câu hỏi chưa import trong batch đang xử lý.");
        if (write(row).length() > 2_000_000)
            throw new ApiError(413, "Nội dung câu hỏi quá lớn.");
        String certificationId = str(batch.get("certificationId"));
        List<Map<String, Object>> issues = new ArrayList<>();
        validateQuestionShape(row, issues);
        String key = str(row.get("scenarioKey")), scenarioId = str(row.get("scenarioId"));
        if (!key.isBlank() && !scenarioId.isBlank())
            addIssue(issues, "AMBIGUOUS_SCENARIO", "scenarioKey", "Chỉ chọn scenarioKey hoặc scenarioId.");
        if (str(row.get("externalId")).length() > 240)
            addIssue(issues, "EXTERNAL_ID_TOO_LONG", "externalId", "externalId tối đa 240 ký tự.");
        if (!key.isBlank()) {
            var matches = store.rows(
                    "SELECT * FROM import_batch_items WHERE batch_id=? AND record_type='scenario' AND external_key=?",
                    batchId, key);
            if (matches.isEmpty() || "invalid".equals(matches.getFirst().get("status")))
                addIssue(issues, "INVALID_SCENARIO_REFERENCE", "scenarioKey",
                        "Scenario không tồn tại hoặc chưa hợp lệ.");
            else if ("imported".equals(matches.getFirst().get("status")))
                scenarioId = str(matches.getFirst().get("createdEntityId"));
            if (integer(row.get("position")) == null || integer(row.get("position")) < 0)
                addIssue(issues, "INVALID_POSITION", "position", "Câu hỏi trong scenario cần thứ tự không âm.");
        }
        var body = questionBody(row, certificationId, scenarioId);
        if (!key.isBlank() && scenarioId.isBlank())
            body.put("position", null);
        issues.addAll(questions.validateForImport(body, certificationId));
        if (!scenarioId.isBlank() && integer(row.get("position")) != null
                && store.count(
                        "SELECT COUNT(*) FROM questions WHERE scenario_id=? AND position=? AND deleted_at IS NULL",
                        scenarioId, integer(row.get("position"))) > 0)
            addIssue(issues, "DUPLICATE_POSITION", "position", "Thứ tự đã được sử dụng trong scenario.");
        for (var other : store.rows(
                "SELECT * FROM import_batch_items WHERE batch_id=? AND record_type='question' AND id<>? AND status='valid'",
                batchId, itemId)) {
            var data = obj(other.get("data"));
            if ((!key.isBlank() && key.equals(str(data.get("scenarioKey")))
                    || !scenarioId.isBlank() && scenarioId.equals(str(data.get("scenarioId"))))
                    && row.get("position") != null && row.get("position").equals(data.get("position")))
                addIssue(issues, "DUPLICATE_POSITION", "position", "Thứ tự đã được sử dụng trong batch.");
        }
        store.update("import_batch_items", itemId, map("data_json", write(row),
                "external_key",
                str(row.get("externalId")).substring(0, Math.min(240, str(row.get("externalId")).length())),
                "fingerprint", Json.hash(map("type", row.get("type"), "content", row.get("content"))),
                "status", hasErrors(issues) ? "invalid" : "valid", "issues_json", write(issues)));
        markCommitDuplicates(
                store.rows("SELECT * FROM import_batch_items WHERE batch_id=? ORDER BY row_index", batchId),
                certificationId);
        refreshCounts(batchId, str(batch.get("status")),
                str(batch.get("completedAt")).isBlank() ? null : str(batch.get("completedAt")));
        store.audit("REPAIR", "import_batch_item", itemId, map("batchId", batchId));
        return item(batchId, itemId);
    }

    public Map<String, Object> history(int page, int pageSize) {
        page = Math.max(1, page);
        pageSize = Math.min(100, Math.max(1, pageSize));
        long total = store.count("SELECT COUNT(*) FROM import_batches");
        return map("items", store.rows(
                "SELECT * FROM import_batches ORDER BY created_at DESC LIMIT ? OFFSET ?",
                pageSize, (page - 1) * pageSize), "page", page, "pageSize", pageSize, "total", total);
    }

    public String errorCsv(String batchId) {
        store.get("import_batches", batchId);
        StringBuilder csv = new StringBuilder("row,type,status,externalId,code,jsonPath,message\r\n");
        for (Map<String, Object> item : store.rows(
                "SELECT row_index,record_type,external_key,status,issues_json FROM import_batch_items WHERE batch_id=? AND status IN ('invalid','duplicate','skipped') ORDER BY record_type,row_index",
                batchId)) {
            List<Map<String, Object>> issues = listIssues(item.get("issues"));
            if (issues.isEmpty()) {
                appendCsv(csv, item, Map.of("code", "", "jsonPath", "", "message", "Không thể import bản ghi."));
            } else {
                for (Map<String, Object> issue : issues)
                    appendCsv(csv, item, issue);
            }
        }
        return csv.toString();
    }

    private List<Map<String, Object>> validateScenario(Map<String, Object> scenario) {
        List<Map<String, Object>> issues = new ArrayList<>();
        validateAllowedKeys(scenario, Set.of("key", "title", "kind", "content", "mediaIds"), "scenario", issues);
        for (String field : List.of("key", "title", "kind")) {
            if (scenario.containsKey(field) && scenario.get(field) != null
                    && !(scenario.get(field) instanceof String))
                addIssue(issues, "INVALID_FIELD_TYPE", field, field + " phải là chuỗi.");
        }
        String title = str(scenario.get("title"));
        String kind = str(scenario.get("kind"));
        Set<String> mediaIds = new HashSet<>(list(scenario.get("mediaIds")).stream().map(Json::str).toList());
        if (scenario.get("mediaIds") != null && !(scenario.get("mediaIds") instanceof List<?>))
            addIssue(issues, "INVALID_MEDIA_IDS", "mediaIds", "mediaIds phải là một mảng.");
        if (title.isBlank())
            addIssue(issues, "MISSING_TITLE", "title", "Cần khai báo tiêu đề Scenario.");
        if (!List.of("case_study", "series").contains(kind))
            addIssue(issues, "INVALID_SCENARIO_KIND", "kind", "kind phải là case_study hoặc series.");
        if (obj(scenario.get("content")).isEmpty())
            addIssue(issues, "MISSING_SCENARIO_CONTENT", "content", "Cần khai báo nội dung Scenario.");
        for (Object value : list(scenario.get("mediaIds"))) {
            String mediaId = str(value);
            if (store.count("SELECT COUNT(*) FROM media_assets WHERE id=?", mediaId) == 0)
                addIssue(issues, "MISSING_MEDIA", "mediaIds", "Không tìm thấy media ID: " + mediaId);
        }
        Matcher references = MEDIA_REFERENCE.matcher(Json.write(scenario.get("content")));
        while (references.find()) {
            String mediaId = references.group(1);
            if (!mediaIds.contains(mediaId)
                    || store.count("SELECT COUNT(*) FROM media_assets WHERE id=?", mediaId) == 0)
                addIssue(issues, "MISSING_MEDIA_REFERENCE", "content",
                        "Media reference chưa được khai báo hoặc không tồn tại: " + mediaId);
        }
        return issues;
    }

    private void validateQuestionShape(Map<String, Object> question, List<Map<String, Object>> issues) {
        validateAllowedKeys(question, Set.of("externalId", "type", "difficulty", "language", "content", "source",
                "tags", "mediaIds", "scenarioKey", "scenarioId", "position"), "question", issues);
        Map<String, Object> content = obj(question.get("content"));
        validateAllowedKeys(content, Set.of("stem", "explanation", "interaction", "answer"), "content", issues);
        if (question.get("content") != null && !(question.get("content") instanceof Map<?, ?>))
            addIssue(issues, "INVALID_CONTENT_SHAPE", "content", "content phải là một object JSON.");
        if (question.get("source") != null && !(question.get("source") instanceof Map<?, ?>))
            addIssue(issues, "INVALID_SOURCE_SHAPE", "source", "source phải là một object JSON.");
        if (question.get("tags") != null && !(question.get("tags") instanceof List<?>))
            addIssue(issues, "INVALID_TAGS", "tags", "tags phải là một mảng.");
        if (question.get("mediaIds") != null && !(question.get("mediaIds") instanceof List<?>))
            addIssue(issues, "INVALID_MEDIA_IDS", "mediaIds", "mediaIds phải là một mảng.");
        for (String field : List.of("externalId", "type", "difficulty", "language", "scenarioKey", "scenarioId")) {
            if (question.containsKey(field) && question.get(field) != null
                    && !(question.get(field) instanceof String))
                addIssue(issues, "INVALID_FIELD_TYPE", field, field + " phải là chuỗi.");
        }
    }

    private void validateAllowedKeys(Map<String, Object> value, Set<String> allowed, String path,
            List<Map<String, Object>> issues) {
        for (String field : value.keySet())
            if (!allowed.contains(field))
                addIssue(issues, "UNKNOWN_FIELD", path + "." + field,
                        "Trường không được hỗ trợ trong JSON import.");
    }

    private Map<String, Object> questionBody(Map<String, Object> row, String certificationId, String scenarioId) {
        return map(
                "certificationId", certificationId,
                "type", row.get("type"),
                "difficulty", row.getOrDefault("difficulty", "medium"),
                "language", row.getOrDefault("language", "vi"),
                "content", row.get("content"),
                "source", row.getOrDefault("source", Map.of()),
                "tags", row.getOrDefault("tags", List.of()),
                "mediaIds", row.getOrDefault("mediaIds", List.of()),
                "scenarioId", scenarioId,
                "position", row.get("position"));
    }

    private void saveItem(String batchId, String type, int rowIndex, String externalKey, Map<String, Object> data,
            String status, String fingerprint, List<Map<String, Object>> issues) {
        String storedExternalKey = externalKey.isBlank() ? null
                : externalKey.length() > 240 ? externalKey.substring(0, 240) : externalKey;
        store.insert("import_batch_items", map(
                "id", UUID.randomUUID().toString(),
                "batch_id", batchId,
                "record_type", type,
                "row_index", rowIndex,
                "external_key", storedExternalKey,
                "data_json", write(data),
                "status", status,
                "fingerprint", fingerprint,
                "issues_json", write(issues),
                "created_entity_id", null,
                "created_at", Instant.now().toString()));
    }

    private void refreshCounts(String batchId, String status, String completedAt) {
        int total = (int) store.count("SELECT COUNT(*) FROM import_batch_items WHERE batch_id=?", batchId);
        int valid = (int) store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND record_type='question' AND status='valid'",
                batchId);
        int invalid = (int) store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND status='invalid'", batchId);
        int duplicates = (int) store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND status='duplicate'", batchId);
        int imported = (int) store.count(
                "SELECT COUNT(*) FROM import_batch_items WHERE batch_id=? AND record_type='question' AND status='imported'",
                batchId);
        store.update("import_batches", batchId, map(
                "status", status,
                "total_count", total,
                "valid_count", valid,
                "invalid_count", invalid,
                "duplicate_count", duplicates,
                "imported_count", imported,
                "completed_at", completedAt));
    }

    private void markCommitDuplicates(List<Map<String, Object>> items, String certificationId) {
        Set<String> existingContent = new HashSet<>();
        Set<String> existingExternalIds = new HashSet<>();
        for (Map<String, Object> existing : store.rows(
                "SELECT type,content_hash,source_key,external_id FROM questions WHERE certification_id=? AND deleted_at IS NULL",
                certificationId)) {
            existingContent.add(str(existing.get("type")) + ":" + str(existing.get("contentHash")));
            if (!str(existing.get("externalId")).isBlank())
                existingExternalIds.add(str(existing.get("sourceKey")) + ":" + str(existing.get("externalId")));
        }
        Set<String> seenContent = new HashSet<>();
        Set<String> seenExternalIds = new HashSet<>();
        for (Map<String, Object> item : items) {
            if (!"question".equals(item.get("recordType")) || !"valid".equals(item.get("status")))
                continue;
            Map<String, Object> data = obj(item.get("data"));
            String type = str(data.get("type"));
            String contentHash = Json.hash(obj(data.get("content")));
            String externalId = str(data.get("externalId"));
            String externalKey = SOURCE_KEY + ":" + externalId;
            boolean duplicate = existingContent.contains(type + ":" + contentHash)
                    || seenContent.contains(type + ":" + contentHash);
            if (!externalId.isBlank())
                duplicate |= existingExternalIds.contains(externalKey) || seenExternalIds.contains(externalKey);
            if (duplicate) {
                List<Map<String, Object>> issues = new ArrayList<>(listIssues(item.get("issues")));
                QuestionValidator.issue(issues, "DUPLICATE_QUESTION", "warning", "externalId",
                        "Một bản ghi trùng đã được lưu sau bước preview; dòng này không được import.");
                store.update("import_batch_items", str(item.get("id")),
                        map("status", "duplicate", "issues_json", write(issues)));
                item.put("status", "duplicate");
                item.put("issues", issues);
            } else {
                seenContent.add(type + ":" + contentHash);
                if (!externalId.isBlank())
                    seenExternalIds.add(externalKey);
            }
        }
    }

    private void addIssue(List<Map<String, Object>> issues, String code, String path, String message) {
        QuestionValidator.issue(issues, code, "error", path, message);
    }

    private boolean hasErrors(List<Map<String, Object>> issues) {
        return issues.stream().anyMatch(issue -> "error".equals(issue.get("severity")));
    }

    private Integer integer(Object value) {
        if (!(value instanceof Number number))
            return null;
        double numeric = number.doubleValue();
        int integer = number.intValue();
        return Double.isFinite(numeric) && numeric == integer ? integer : null;
    }

    private List<Map<String, Object>> listIssues(Object value) {
        List<Map<String, Object>> issues = new ArrayList<>();
        for (Object item : list(value))
            issues.add(obj(item));
        return issues;
    }

    private void appendCsv(StringBuilder csv, Map<String, Object> item, Map<String, Object> issue) {
        csv.append(csvValue(item.get("rowIndex"))).append(',')
                .append(csvValue(item.get("recordType"))).append(',')
                .append(csvValue(item.get("status"))).append(',')
                .append(csvValue(item.get("externalKey"))).append(',')
                .append(csvValue(issue.get("code"))).append(',')
                .append(csvValue(issue.get("jsonPath"))).append(',')
                .append(csvValue(issue.get("message"))).append("\r\n");
    }

    private String csvValue(Object value) {
        String text = str(value);
        if (text.matches("^[=+@\\-\\t\\r].*"))
            text = "'" + text;
        return "\"" + text.replace("\"", "\"\"") + "\"";
    }
}
