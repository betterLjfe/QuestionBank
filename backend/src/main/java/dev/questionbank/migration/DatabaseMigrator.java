package dev.questionbank.migration;

import java.util.List;

import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

/**
 * Versioned Java migrations for the local database. Applied migrations are
 * immutable.
 */
@Component
@Order(0)
public class DatabaseMigrator implements ApplicationRunner {
        private final JdbcTemplate jdbc;
        private final dev.questionbank.service.NoteImageStorage images;

        public DatabaseMigrator(JdbcTemplate jdbc) {
                this(jdbc, new dev.questionbank.service.NoteImageStorage("./data/note-images"));
        }

        @org.springframework.beans.factory.annotation.Autowired
        public DatabaseMigrator(JdbcTemplate jdbc, dev.questionbank.service.NoteImageStorage images) {
                this.jdbc = jdbc;
                this.images = images;
        }

        @Override
        @Transactional
        public void run(ApplicationArguments args) {
                jdbc.execute(
                                "CREATE TABLE IF NOT EXISTS schema_migrations (version INTEGER PRIMARY KEY, applied_at VARCHAR(40) NOT NULL)");
                apply(1, V1);
                apply(2, V2);
                apply(3, V3);
                apply(4, V4);
                migrateNoteImages();
        }

        private void migrateNoteImages() {
                if (jdbc.queryForObject("SELECT COUNT(*) FROM schema_migrations WHERE version=5", Integer.class) > 0)
                        return;
                jdbc.execute("ALTER TABLE question_note_images ADD COLUMN IF NOT EXISTS file_path VARCHAR(240)");
                boolean hasContent = jdbc.queryForObject("SELECT COUNT(*) FROM INFORMATION_SCHEMA.COLUMNS WHERE TABLE_NAME='QUESTION_NOTE_IMAGES' AND COLUMN_NAME='CONTENT'", Integer.class) > 0;
                if (hasContent) {
                        // Read one BLOB at a time. Keep legacy bytes until every image has been copied.
                        for (String id : jdbc.queryForList("SELECT id FROM question_note_images", String.class)) {
                                byte[] content = jdbc.queryForObject("SELECT content FROM question_note_images WHERE id=?", byte[].class, id);
                                try {
                                        String key = images.write(id, content);
                                        jdbc.update("UPDATE question_note_images SET file_path=? WHERE id=?", key, id);
                                } catch (java.io.IOException ex) {
                                        throw new IllegalStateException("Cannot migrate note image " + id, ex);
                                }
                        }
                }
                jdbc.execute("ALTER TABLE question_note_images ALTER COLUMN file_path SET NOT NULL");
                jdbc.execute("ALTER TABLE question_note_images DROP COLUMN IF EXISTS content");
                jdbc.update("INSERT INTO schema_migrations (version, applied_at) VALUES (5, CURRENT_TIMESTAMP())");
        }

        private void apply(int version, List<String> statements) {
                Integer present = jdbc.queryForObject("SELECT COUNT(*) FROM schema_migrations WHERE version=?",
                                Integer.class,
                                version);
                if (present != null && present > 0)
                        return;
                int legacyTableCount = version == 1 ? legacySchemaTableCount() : 0;
                if (legacyTableCount > 0) {
                        if (legacyTableCount != LEGACY_TABLES.size())
                                throw new IllegalStateException(
                                                "Database cũ không đầy đủ; không thể tự động đánh dấu migration v1.");
                        jdbc.update("INSERT INTO schema_migrations (version, applied_at) VALUES (?, CURRENT_TIMESTAMP())",
                                        version);
                        return;
                }
                statements.forEach(jdbc::execute);
                jdbc.update("INSERT INTO schema_migrations (version, applied_at) VALUES (?, CURRENT_TIMESTAMP())",
                                version);
        }

        private int legacySchemaTableCount() {
                String placeholders = String.join(",", java.util.Collections.nCopies(LEGACY_TABLES.size(), "?"));
                return jdbc.queryForObject(
                                "SELECT COUNT(*) FROM INFORMATION_SCHEMA.TABLES WHERE TABLE_SCHEMA='PUBLIC' AND TABLE_NAME IN ("
                                                + placeholders + ")",
                                Integer.class, LEGACY_TABLES.toArray());
        }

        private static final List<String> LEGACY_TABLES = List.of("CERTIFICATIONS", "TOPICS", "SCENARIOS", "QUESTIONS",
                        "QUESTION_TOPICS", "MEDIA_ASSETS", "AUDIT_LOGS");
        private static final List<String> V1 = List.of(
                        "CREATE TABLE certifications (id VARCHAR(36) PRIMARY KEY, provider VARCHAR(160) NOT NULL, code VARCHAR(80) NOT NULL, name VARCHAR(240) NOT NULL, description CLOB NOT NULL, version VARCHAR(80) NOT NULL, categories_json CLOB NOT NULL, active BOOLEAN NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0, created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL, UNIQUE(provider,code,version))",
                        "CREATE TABLE topics (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL REFERENCES certifications(id), parent_id VARCHAR(36) REFERENCES topics(id), name VARCHAR(240) NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0)",
                        "CREATE TABLE scenarios (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL REFERENCES certifications(id), title VARCHAR(240) NOT NULL, kind VARCHAR(24) NOT NULL CHECK(kind IN ('case_study','series')), content_json CLOB NOT NULL, navigation_policy_json CLOB NOT NULL, media_ids_json CLOB NOT NULL, content_hash VARCHAR(64) NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0, archived BOOLEAN NOT NULL DEFAULT FALSE, created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL)",
                        "CREATE TABLE questions (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL REFERENCES certifications(id), type VARCHAR(40) NOT NULL, difficulty VARCHAR(20) NOT NULL, language VARCHAR(32) NOT NULL, status VARCHAR(24) NOT NULL CHECK(status IN ('Draft','Pending Review','Approved','Rejected','Archived')), scenario_id VARCHAR(36) REFERENCES scenarios(id), position INTEGER, schema_version INTEGER NOT NULL DEFAULT 1, content_json CLOB NOT NULL, source_key VARCHAR(240), external_id VARCHAR(240), source_json CLOB NOT NULL, tags_json CLOB NOT NULL, media_ids_json CLOB NOT NULL, validation_json CLOB NOT NULL, content_hash VARCHAR(64) NOT NULL, approved_hash VARCHAR(64), error_count INTEGER NOT NULL DEFAULT 0, warning_count INTEGER NOT NULL DEFAULT 0, missing_media_count INTEGER NOT NULL DEFAULT 0, duplicate_count INTEGER NOT NULL DEFAULT 0, search_text CLOB NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0, deleted_at VARCHAR(40), created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL, CHECK ((scenario_id IS NULL AND position IS NULL) OR (scenario_id IS NOT NULL AND position >= 0)), UNIQUE(scenario_id,position))",
                        "CREATE TABLE question_topics (question_id VARCHAR(36) NOT NULL REFERENCES questions(id), topic_id VARCHAR(36) NOT NULL REFERENCES topics(id), PRIMARY KEY(question_id,topic_id))",
                        "CREATE TABLE media_assets (id VARCHAR(36) PRIMARY KEY, replaces_id VARCHAR(36) REFERENCES media_assets(id), display_name VARCHAR(240) NOT NULL, storage_key VARCHAR(80) NOT NULL, sha256 VARCHAR(64) NOT NULL, detected_mime VARCHAR(80) NOT NULL, byte_size BIGINT NOT NULL, width INTEGER NOT NULL, height INTEGER NOT NULL, archived BOOLEAN NOT NULL DEFAULT FALSE, lock_version BIGINT NOT NULL DEFAULT 0, created_at VARCHAR(40) NOT NULL)",
                        "CREATE TABLE audit_logs (id VARCHAR(36) PRIMARY KEY, actor VARCHAR(80) NOT NULL, action VARCHAR(80) NOT NULL, entity_type VARCHAR(40) NOT NULL, entity_id VARCHAR(36) NOT NULL, details_json CLOB NOT NULL, correlation_id VARCHAR(36) NOT NULL, created_at VARCHAR(40) NOT NULL)",
                        "CREATE INDEX idx_question_filters ON questions(certification_id,status,deleted_at)",
                        "CREATE INDEX idx_question_type ON questions(type,difficulty,language)",
                        "CREATE INDEX idx_question_updated ON questions(updated_at,id)",
                        "CREATE INDEX idx_topic_question ON question_topics(topic_id,question_id)",
                        "CREATE INDEX idx_media_hash ON media_assets(sha256)",
                        "CREATE INDEX idx_audit_entity ON audit_logs(entity_type,entity_id,created_at)");
        private static final List<String> V4 = List.of(
                        "CREATE TABLE question_notes (id VARCHAR(36) PRIMARY KEY, user_id VARCHAR(36) NOT NULL REFERENCES learner_users(id) ON DELETE CASCADE, question_id VARCHAR(36) NOT NULL REFERENCES questions(id) ON DELETE CASCADE, note_text CLOB NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0, UNIQUE(user_id,question_id))",
                        "CREATE TABLE question_note_images (id VARCHAR(36) PRIMARY KEY, note_id VARCHAR(36) NOT NULL REFERENCES question_notes(id) ON DELETE CASCADE, content BLOB NOT NULL)");
        private static final List<String> V3 = List.of(
                        "CREATE TABLE learner_users (id VARCHAR(36) PRIMARY KEY, username VARCHAR(80) NOT NULL UNIQUE, password_hash VARCHAR(256) NOT NULL, created_at VARCHAR(40) NOT NULL)",
                        "CREATE TABLE learner_tokens (id VARCHAR(64) PRIMARY KEY, user_id VARCHAR(36) NOT NULL REFERENCES learner_users(id), expires_at VARCHAR(40) NOT NULL)",
                        "CREATE INDEX idx_learner_tokens_user ON learner_tokens(user_id)",
                        "CREATE TABLE practice_sessions (id VARCHAR(36) PRIMARY KEY, user_id VARCHAR(36) NOT NULL REFERENCES learner_users(id), certification_id VARCHAR(36) NOT NULL REFERENCES certifications(id), topic_id VARCHAR(36) REFERENCES topics(id), mode VARCHAR(16) NOT NULL CHECK(mode IN ('PRACTICE','REVIEW','MOCK')), status VARCHAR(16) NOT NULL CHECK(status IN ('ACTIVE','PAUSED','COMPLETED')), question_ids_json CLOB NOT NULL, current_index INTEGER NOT NULL DEFAULT 0, draft_json CLOB NOT NULL, lock_version BIGINT NOT NULL DEFAULT 0, request_key VARCHAR(80) NOT NULL, request_hash VARCHAR(64) NOT NULL, created_at VARCHAR(40) NOT NULL, updated_at VARCHAR(40) NOT NULL, completed_at VARCHAR(40), UNIQUE(user_id,request_key))",
                        "CREATE INDEX idx_sessions_user_updated ON practice_sessions(user_id,updated_at)",
                        "CREATE TABLE question_progress (user_id VARCHAR(36) NOT NULL REFERENCES learner_users(id), question_id VARCHAR(36) NOT NULL REFERENCES questions(id), status VARCHAR(16) NOT NULL CHECK(status IN ('CORRECT','WRONG','REVIEWING','MASTERED')), correct_count INTEGER NOT NULL, wrong_count INTEGER NOT NULL, correct_streak INTEGER NOT NULL, last_answered_at VARCHAR(40) NOT NULL, PRIMARY KEY(user_id,question_id))",
                        "CREATE INDEX idx_progress_review ON question_progress(user_id,status,question_id)",
                        "CREATE TABLE answer_history (id VARCHAR(36) PRIMARY KEY, user_id VARCHAR(36) NOT NULL REFERENCES learner_users(id), question_id VARCHAR(36) NOT NULL REFERENCES questions(id), session_id VARCHAR(36) NOT NULL REFERENCES practice_sessions(id), answer_json CLOB NOT NULL, correct BOOLEAN NOT NULL, duration_ms BIGINT NOT NULL, answered_at VARCHAR(40) NOT NULL, request_key VARCHAR(80) NOT NULL, request_hash VARCHAR(64) NOT NULL, question_hash VARCHAR(64) NOT NULL, feedback_json CLOB NOT NULL, UNIQUE(user_id,request_key), UNIQUE(session_id,question_id))",
                        "CREATE INDEX idx_history_user_time ON answer_history(user_id,answered_at)",
                        "CREATE INDEX idx_history_question ON answer_history(user_id,question_id,answered_at)");
        private static final List<String> V2 = List.of(
                        "CREATE TABLE import_batches (id VARCHAR(36) PRIMARY KEY, certification_id VARCHAR(36) NOT NULL REFERENCES certifications(id), source_name VARCHAR(240) NOT NULL, source_hash VARCHAR(64) NOT NULL, status VARCHAR(24) NOT NULL, total_count INTEGER NOT NULL DEFAULT 0, valid_count INTEGER NOT NULL DEFAULT 0, invalid_count INTEGER NOT NULL DEFAULT 0, duplicate_count INTEGER NOT NULL DEFAULT 0, imported_count INTEGER NOT NULL DEFAULT 0, created_at VARCHAR(40) NOT NULL, completed_at VARCHAR(40))",
                        "ALTER TABLE questions ADD COLUMN import_batch_id VARCHAR(36) REFERENCES import_batches(id)",
                        "ALTER TABLE scenarios ADD COLUMN import_batch_id VARCHAR(36) REFERENCES import_batches(id)",
                        "CREATE TABLE import_batch_items (id VARCHAR(36) PRIMARY KEY, batch_id VARCHAR(36) NOT NULL REFERENCES import_batches(id), record_type VARCHAR(16) NOT NULL, row_index INTEGER NOT NULL, external_key VARCHAR(240), data_json CLOB NOT NULL, status VARCHAR(24) NOT NULL, fingerprint VARCHAR(64), issues_json CLOB NOT NULL, created_entity_id VARCHAR(36), created_at VARCHAR(40) NOT NULL, UNIQUE(batch_id,record_type,row_index))",
                        "CREATE INDEX idx_import_batches_created ON import_batches(created_at)",
                        "CREATE INDEX idx_import_items_batch_status ON import_batch_items(batch_id,status)",
                        "CREATE INDEX idx_question_import_batch ON questions(import_batch_id)",
                        "CREATE INDEX idx_scenario_import_batch ON scenarios(import_batch_id)",
                        "CREATE INDEX idx_question_external_id ON questions(certification_id,source_key,external_id)");
}
