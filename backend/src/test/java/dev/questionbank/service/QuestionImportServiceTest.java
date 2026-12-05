package dev.questionbank.service;

import static dev.questionbank.support.Json.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DriverManagerDataSource;

import dev.questionbank.persistence.Store;

class QuestionImportServiceTest {
        private Store store;
        private QuestionService questionService;
        private QuestionImportService importService;
        private String certificationId;

        @BeforeEach
        void setUp() {
                var dataSource = new DriverManagerDataSource(
                                "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1", "sa", "");
                JdbcTemplate jdbc = new JdbcTemplate(dataSource);
                jdbc.execute("CREATE TABLE certifications (id VARCHAR(36) PRIMARY KEY)");
                jdbc.execute("CREATE TABLE import_batches (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL, source_name VARCHAR(240) NOT NULL, source_hash VARCHAR(64) NOT NULL, status VARCHAR(24) NOT NULL, total_count INTEGER NOT NULL, valid_count INTEGER NOT NULL, invalid_count INTEGER NOT NULL, duplicate_count INTEGER NOT NULL, imported_count INTEGER NOT NULL, created_at VARCHAR(40) NOT NULL, completed_at VARCHAR(40))");
                jdbc.execute("CREATE TABLE scenarios (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL, title VARCHAR(240) NOT NULL, kind VARCHAR(24) NOT NULL, content_json CLOB NOT NULL, navigation_policy_json CLOB NOT NULL, media_ids_json CLOB NOT NULL, content_hash VARCHAR(64) NOT NULL, lock_version BIGINT NOT NULL, archived BOOLEAN NOT NULL, created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL, import_batch_id VARCHAR(36))");
                jdbc.execute("CREATE TABLE questions (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL, type VARCHAR(40) NOT NULL, difficulty VARCHAR(20) NOT NULL, language VARCHAR(32) NOT NULL, status VARCHAR(24) NOT NULL, scenario_id VARCHAR(36), position INTEGER, schema_version INTEGER NOT NULL, content_json CLOB NOT NULL, source_key VARCHAR(240), external_id VARCHAR(240), source_json CLOB NOT NULL, tags_json CLOB NOT NULL, media_ids_json CLOB NOT NULL, validation_json CLOB NOT NULL, content_hash VARCHAR(64) NOT NULL, approved_hash VARCHAR(64), error_count INTEGER NOT NULL, warning_count INTEGER NOT NULL, missing_media_count INTEGER NOT NULL, duplicate_count INTEGER NOT NULL, search_text CLOB NOT NULL, lock_version BIGINT NOT NULL, deleted_at VARCHAR(40), created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL, import_batch_id VARCHAR(36), UNIQUE(scenario_id,position))");
                jdbc.execute("CREATE TABLE media_assets (id VARCHAR(36) PRIMARY KEY)");
                jdbc.execute("CREATE TABLE audit_logs (id VARCHAR(36) PRIMARY KEY, actor VARCHAR(80) NOT NULL, action VARCHAR(80) NOT NULL, entity_type VARCHAR(40) NOT NULL, entity_id VARCHAR(36) NOT NULL, details_json CLOB NOT NULL, correlation_id VARCHAR(36) NOT NULL, created_at VARCHAR(40) NOT NULL)");
                jdbc.execute("CREATE TABLE import_batch_items (id VARCHAR(36) PRIMARY KEY, batch_id VARCHAR(36) NOT NULL, record_type VARCHAR(16) NOT NULL, row_index INTEGER NOT NULL, external_key VARCHAR(240), data_json CLOB NOT NULL, status VARCHAR(24) NOT NULL, fingerprint VARCHAR(64), issues_json CLOB NOT NULL, created_entity_id VARCHAR(36), created_at VARCHAR(40) NOT NULL, UNIQUE(batch_id,record_type,row_index))");

                store = new Store(jdbc);
                certificationId = UUID.randomUUID().toString();
                store.insert("certifications", map("id", certificationId));
                questionService = new QuestionService(store);
                importService = new QuestionImportService(store, questionService, new ScenarioService(store));
        }

        @Test
        void importsValidRowsSkipsInvalidAndDuplicateRowsAndDeletesOnlyBatchRecords() {
                Map<String, Object> document = testDocument();
                Map<String, Object> preview = importService.preview(document);
                Map<String, Object> batch = asMap(preview.get("batch"));
                String batchId = String.valueOf(batch.get("id"));

                assertEquals(2, batch.get("validCount"));
                assertEquals(1, batch.get("invalidCount"));

                Map<String, Object> committed = importService.commit(batchId);
                assertEquals(2, asMap(committed.get("batch")).get("importedCount"));
                importService.commit(batchId);
                assertEquals(2, store.count(
                                "SELECT COUNT(*) FROM questions WHERE import_batch_id=? AND deleted_at IS NULL",
                                batchId));
                assertEquals(1, store.count("SELECT COUNT(*) FROM scenarios WHERE import_batch_id=? AND archived=FALSE",
                                batchId));

                Map<String, Object> duplicatePreview = importService.preview(document);
                Map<String, Object> duplicateBatch = asMap(duplicatePreview.get("batch"));
                assertEquals(2, duplicateBatch.get("duplicateCount"));
                assertEquals(0, duplicateBatch.get("validCount"));
                importService.commit(String.valueOf(duplicateBatch.get("id")));
                assertEquals(2, store.count("SELECT COUNT(*) FROM questions WHERE deleted_at IS NULL"));

                importService.delete(batchId);
                assertEquals(0, store.count(
                                "SELECT COUNT(*) FROM questions WHERE import_batch_id=? AND deleted_at IS NULL",
                                batchId));
                assertEquals(1, store.count("SELECT COUNT(*) FROM scenarios WHERE import_batch_id=? AND archived=TRUE",
                                batchId));
        }

        @Test
        void deletingBatchRetainsScenarioReferencedByQuestionOutsideBatch() {
                Map<String, Object> document = testDocument();
                document.put("questions", List.of(question("IMPORTED-1", "Imported question?", 0, true)));
                Map<String, Object> preview = importService.preview(document);
                Map<String, Object> batch = asMap(preview.get("batch"));
                String batchId = String.valueOf(batch.get("id"));
                importService.commit(batchId);
                String scenarioId = String
                                .valueOf(store.rows("SELECT id FROM scenarios WHERE import_batch_id=?", batchId)
                                                .getFirst().get("id"));

                Map<String, Object> manual = question("MANUAL-1", "Manual child question?", 5, true);
                manual.put("certificationId", certificationId);
                manual.put("scenarioId", scenarioId);
                manual.remove("scenarioKey");
                questionService.create(manual);

                importService.delete(batchId);

                assertEquals(1, store.count("SELECT COUNT(*) FROM questions WHERE scenario_id=? AND deleted_at IS NULL",
                                scenarioId));
                assertEquals(0, store.count("SELECT COUNT(*) FROM scenarios WHERE id=? AND archived=TRUE", scenarioId));
        }

        @Test
        void manualCreationStillPersistsDraftsWithValidationErrors() {
                Map<String, Object> question = map(
                                "certificationId", certificationId,
                                "type", "single_choice",
                                "content", map("stem", map("text", ""), "interaction", map(), "answer", map()),
                                "mediaIds", List.of());

                Map<String, Object> created = questionService.create(question);

                assertEquals("Draft", created.get("status"));
                assertTrue(((Number) created.get("errorCount")).intValue() > 0);
        }

        private Map<String, Object> testDocument() {
                Map<String, Object> scenario = map(
                                "key", "scenario-a",
                                "title", "Test scenario",
                                "kind", "series",
                                "content", map("stem", map("text", "Shared context")),
                                "mediaIds", List.of());
                return map(
                                "schemaVersion", 1,
                                "certificationId", certificationId,
                                "sourceName", "test.json",
                                "scenarios", List.of(scenario),
                                "questions", List.of(
                                                question("Q-1", "Question one?", 0, true),
                                                question("Q-BAD", "Invalid question?", 1, false),
                                                question("Q-2", "Question two?", 2, true)));
        }

        @Test
        void importsInvalidContentAsDraftOnlyWhenRequestedAndRetainsErrors() {
                var hotspot = map("externalId", "HOT-DRAFT", "type", "hotspot", "content", map(
                                "stem", map("text", "![Image](https://example.com/image.png)"),
                                "interaction", map(), "answer", map()), "mediaIds", List.of("missing-local-image"));
                var document = map("schemaVersion", 1, "certificationId", certificationId, "questions",
                                List.of(hotspot));
                String batchId = String.valueOf(asMap(importService.preview(document).get("batch")).get("id"));
                assertEquals(0, asMap(importService.commit(batchId).get("batch")).get("importedCount"));
                assertEquals(1, asMap(importService.commit(batchId, true).get("batch")).get("importedCount"));
                var saved = store.rows("SELECT * FROM questions WHERE import_batch_id=?", batchId).getFirst();
                assertEquals("Draft", saved.get("status"));
                assertTrue(((Number) saved.get("errorCount")).intValue() > 0);
                assertEquals(hotspot.get("content"), saved.get("content"));
                importService.commit(batchId, true);
                assertEquals(1, store.count("SELECT COUNT(*) FROM questions WHERE import_batch_id=?", batchId));
                String second = String.valueOf(asMap(importService.preview(document).get("batch")).get("id"));
                assertEquals(0, asMap(importService.commit(second, true).get("batch")).get("importedCount"));
        }

        @Test
        void repairRevivesUnusedScenarioAndDetectsDuplicates() {
                var document = testDocument();
                document.put("questions", List.of(question("ONLY", "Needs repair", 0, false)));
                String batchId = String.valueOf(asMap(importService.preview(document).get("batch")).get("id"));
                importService.commit(batchId);
                assertEquals(0, store.count("SELECT COUNT(*) FROM scenarios WHERE import_batch_id=?", batchId));
                String itemId = String.valueOf(store
                                .rows("SELECT id FROM import_batch_items WHERE batch_id=? AND record_type='question'",
                                                batchId)
                                .getFirst().get("id"));
                assertEquals("valid", importService.repair(batchId, itemId, question("ONLY", "Now repaired", 0, true))
                                .get("status"));
                assertEquals(1, asMap(importService.commit(batchId).get("batch")).get("importedCount"));
                assertEquals(1, store.count("SELECT COUNT(*) FROM scenarios WHERE import_batch_id=?", batchId));

                var second = testDocument();
                String secondId = String.valueOf(asMap(importService.preview(second).get("batch")).get("id"));
                String badId = String.valueOf(store
                                .rows("SELECT id FROM import_batch_items WHERE batch_id=? AND external_key='Q-BAD'",
                                                secondId)
                                .getFirst().get("id"));
                assertEquals("duplicate", importService
                                .repair(secondId, badId, question("ONLY", "Different text", 1, true)).get("status"));
                assertEquals("invalid", importService
                                .repair(secondId, badId, question("NEW", "Different text", 0, true)).get("status"));
        }

        @Test
        void repairsInvalidRowAfterPartialImportWithoutRecreatingImportedQuestionsOrScenario() {
                var preview = importService.preview(testDocument());
                String id = String.valueOf(asMap(preview.get("batch")).get("id"));
                importService.commit(id);
                var bad = store.rows("SELECT * FROM import_batch_items WHERE batch_id=? AND external_key='Q-BAD'", id)
                                .getFirst();
                String itemId = String.valueOf(bad.get("id"));
                var stillInvalid = importService.repair(id, itemId, question("Q-BAD", "Updated draft?", 1, false));
                assertEquals("invalid", stillInvalid.get("status"));
                assertEquals("Updated draft?",
                                asMap(asMap(asMap(stillInvalid.get("data")).get("content")).get("stem")).get("text"));
                var repaired = importService.repair(id, itemId, question("Q-BAD", "Repaired question?", 1, true));
                assertEquals("valid", repaired.get("status"));
                assertEquals(1, asMap(importService.details(id, 1, 100).get("batch")).get("validCount"));
                assertEquals(3, asMap(importService.commit(id).get("batch")).get("importedCount"));
                importService.commit(id);
                assertEquals(3, store.count("SELECT COUNT(*) FROM questions WHERE import_batch_id=?", id));
                assertEquals(1, store.count("SELECT COUNT(*) FROM scenarios WHERE import_batch_id=?", id));
                org.junit.jupiter.api.Assertions.assertThrows(dev.questionbank.api.ApiError.class,
                                () -> importService.repair(id, itemId, question("Q-BAD", "Overwrite?", 1, true)));
        }

        @Test
        void repairsHotspotMediaAndAnswerAndRejectsCrossBatchEdits() {
                var hotspot = map("externalId", "HOT-1", "type", "hotspot", "content", map(
                                "stem", map("text", "Select a region"), "interaction", map(), "answer", map()),
                                "mediaIds", List.of());
                var document = map("schemaVersion", 1, "certificationId", certificationId, "questions",
                                List.of(hotspot));
                String id = String.valueOf(asMap(importService.preview(document).get("batch")).get("id"));
                var item = store.rows("SELECT * FROM import_batch_items WHERE batch_id=?", id).getFirst();
                String itemId = String.valueOf(item.get("id"));
                String mediaId = UUID.randomUUID().toString();
                store.insert("media_assets", map("id", mediaId));
                hotspot.put("mediaIds", List.of(mediaId));
                asMap(hotspot.get("content")).put("interaction", map("mediaVersionId", mediaId));
                asMap(hotspot.get("content")).put("answer",
                                map("regions", List.of(map("x", 0.1, "y", 0.1, "width", 0.3, "height", 0.2))));
                assertEquals("valid", importService.repair(id, itemId, hotspot).get("status"));
                String other = String.valueOf(asMap(importService.preview(document).get("batch")).get("id"));
                org.junit.jupiter.api.Assertions.assertThrows(dev.questionbank.api.ApiError.class,
                                () -> importService.repair(other, itemId, hotspot));
                assertEquals(1, asMap(importService.commit(id).get("batch")).get("importedCount"));
                importService.delete(other);
                var otherItem = store.rows("SELECT id FROM import_batch_items WHERE batch_id=?", other).getFirst();
                org.junit.jupiter.api.Assertions.assertThrows(dev.questionbank.api.ApiError.class,
                                () -> importService.repair(other, String.valueOf(otherItem.get("id")), hotspot));
        }

        private Map<String, Object> question(String externalId, String stem, int position, boolean valid) {
                Map<String, Object> interaction = valid
                                ? map("options", List.of(
                                                map("id", "a", "content", map("text", "Option A")),
                                                map("id", "b", "content", map("text", "Option B"))))
                                : map("options", List.of(map("id", "a", "content", map("text", "Only option"))));
                return map(
                                "externalId", externalId,
                                "type", "single_choice",
                                "scenarioKey", "scenario-a",
                                "position", position,
                                "content", map(
                                                "stem", map("text", stem),
                                                "interaction", interaction,
                                                "answer", map("optionIds", List.of("a"))),
                                "mediaIds", List.of());
        }

        @SuppressWarnings("unchecked")
        private Map<String, Object> asMap(Object value) {
                return (Map<String, Object>) value;
        }
}
