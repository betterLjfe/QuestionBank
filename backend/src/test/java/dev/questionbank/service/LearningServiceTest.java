package dev.questionbank.service;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.Executors;

import org.junit.jupiter.api.AfterEach;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.context.annotation.AnnotationConfigApplicationContext;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.jdbc.datasource.DataSourceTransactionManager;
import org.springframework.jdbc.datasource.DriverManagerDataSource;
import org.springframework.transaction.PlatformTransactionManager;
import org.springframework.transaction.annotation.EnableTransactionManagement;

import dev.questionbank.api.ApiError;
import dev.questionbank.auth.LearnerAuthService;
import dev.questionbank.migration.DatabaseMigrator;
import dev.questionbank.persistence.Store;
import static dev.questionbank.support.Json.list;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

class LearningServiceTest {
    @EnableTransactionManagement
    static class Config {
        @Bean
        DriverManagerDataSource dataSource() {
            return new DriverManagerDataSource(
                    "jdbc:h2:mem:" + UUID.randomUUID() + ";DB_CLOSE_DELAY=-1;LOCK_TIMEOUT=10000", "sa", "");
        }

        @Bean
        JdbcTemplate jdbc(DriverManagerDataSource ds) {
            return new JdbcTemplate(ds);
        }

        @Bean
        Store store(JdbcTemplate jdbc) {
            return new Store(jdbc);
        }

        @Bean
        PlatformTransactionManager transactionManager(DriverManagerDataSource ds) {
            return new DataSourceTransactionManager(ds);
        }

        @Bean
        dev.questionbank.api.QuestionNoteController notes(Store store, LearnerAuthService auth, JdbcTemplate jdbc) throws java.io.IOException {
            return new dev.questionbank.api.QuestionNoteController(store, auth, jdbc, new dev.questionbank.service.NoteImageStorage(java.nio.file.Files.createTempDirectory("note-images-test-").toString()));
        }

        @Bean
        LearningService learning(Store store) {
            return new LearningService(store, 3);
        }

        @Bean
        LearnerAuthService auth(Store store) {
            return new LearnerAuthService(store);
        }
    }

    AnnotationConfigApplicationContext context;
    Store store;
    LearningService service;
    LearnerAuthService auth;
    String user, other, cert, qid;

    @BeforeEach
    void setup() {
        context = new AnnotationConfigApplicationContext(Config.class);
        store = context.getBean(Store.class);
        service = context.getBean(LearningService.class);
        auth = context.getBean(LearnerAuthService.class);
        var migration = new DatabaseMigrator(store.jdbc);
        migration.run(null);
        migration.run(null);
        user = register("alice");
        other = register("bob");
        cert = UUID.randomUUID().toString();
        store.insert("certifications",
                map("id", cert, "provider", "test", "code", "TEST", "name", "Test", "description", "", "version", "1",
                        "categories_json", "[]", "active", true, "created_at", "2026-01-01", "updated_at",
                        "2026-01-01"));
        qid = str(new QuestionService(store).create(map("certificationId", cert, "type", "single_choice", "content",
                map("stem", "Question", "interaction",
                        map("options", List.of(map("id", "a", "content", "A"), map("id", "b", "content", "B"))),
                        "answer", map("optionIds", List.of("a")), "explanation", "Explanation")))
                .get("id"));
    }

    static org.springframework.web.multipart.MultipartFile upload(byte[] bytes) {
        return new org.springframework.web.multipart.MultipartFile() {
            public String getName() {
                return "files";
            }

            public String getOriginalFilename() {
                return "image.png";
            }

            public String getContentType() {
                return "image/png";
            }

            public boolean isEmpty() {
                return bytes.length == 0;
            }

            public long getSize() {
                return bytes.length;
            }

            public byte[] getBytes() {
                return bytes;
            }

            public java.io.InputStream getInputStream() {
                return new java.io.ByteArrayInputStream(bytes);
            }

            public void transferTo(java.io.File dest) throws java.io.IOException {
                java.nio.file.Files.write(dest.toPath(), bytes);
            }
        };
    }

    @Test
    void privateNotesRequireAnsweredPracticeAndPersistImagesAtomically() throws Exception {
        var notes = context.getBean(dev.questionbank.api.QuestionNoteController.class);
        String token = "Bearer "
                + auth.authenticate(map("username", "alice", "password", "long-test-password"), false).get("token");
        String otherToken = "Bearer "
                + auth.authenticate(map("username", "bob", "password", "long-test-password"), false).get("token");
        var session = service.start(user, map("requestKey", UUID.randomUUID().toString(), "certificationId", cert));
        String sid = str(session.get("id"));
        assertThrows(ApiError.class, () -> notes.save(token, sid, qid, "early", 0, null, null));
        assertThrows(ApiError.class, () -> notes.get(token, sid, qid));
        var question = service.question(user, sid, qid);
        service.answer(user, sid, map("requestKey", UUID.randomUUID().toString(), "questionId", qid, "contentHash",
                question.get("contentHash"), "answer", map("optionIds", List.of("a")), "durationMs", 1));
        var buffer = new java.io.ByteArrayOutputStream();
        javax.imageio.ImageIO.write(new java.awt.image.BufferedImage(2, 2, java.awt.image.BufferedImage.TYPE_INT_RGB),
                "png", buffer);
        var file = upload(buffer.toByteArray());
        var saved = obj(notes.save(token, sid, qid, "my note", 0, null, List.of(file)));
        String image = str(obj(list(saved.get("images")).getFirst()).get("id"));
        assertArrayEquals(buffer.toByteArray(), notes.image(token, image).getBody().getContentAsByteArray());
        var imagePath = notes.image(token, image).getBody().getFile().toPath();
        assertTrue(java.nio.file.Files.exists(imagePath));
        assertTrue(store.get("question_note_images", image).containsKey("filePath"));
        assertFalse(store.get("question_note_images", image).containsKey("content"));
        assertThrows(ApiError.class, () -> notes.image(otherToken, image));
        assertThrows(ApiError.class, () -> notes.image(null, image));
        assertThrows(ApiError.class, () -> notes.save(otherToken, sid, qid, "attack", 1, List.of(image), null));
        assertThrows(ApiError.class, () -> notes.save(token, sid, qid, "stale", 0, null, null));
        var invalid = upload(new byte[] { 1, 2, 3 });
        assertThrows(ApiError.class, () -> notes.save(token, sid, qid, "lost", 1, null, List.of(file, invalid)));
        assertEquals("my note", obj(notes.get(token, sid, qid)).get("noteText"));
        assertNotNull(notes.image(token, image).getBody().getContentAsByteArray());
        var mock = service.start(user,
                map("requestKey", UUID.randomUUID().toString(), "certificationId", cert, "mode", "MOCK"));
        assertThrows(ApiError.class, () -> notes.get(token, str(mock.get("id")), qid));
        String mockId = str(mock.get("id"));
        service.answer(user, mockId, request(false));
        assertThrows(ApiError.class, () -> notes.get(token, mockId, qid));
        service.update(user, mockId, map("version", 1, "status", "COMPLETED"));
        assertEquals("my note", obj(notes.get(token, mockId, qid)).get("noteText"));
        assertThrows(ApiError.class, () -> notes.get(otherToken, mockId, qid));
        try (var paths = java.nio.file.Files.list(imagePath.getParent())) { assertEquals(1, paths.count()); }
        notes.save(token, sid, qid, "", 1, null, null);
        assertFalse(java.nio.file.Files.exists(imagePath));
        assertThrows(ApiError.class, () -> notes.image(token, image));
    }

    @Test
    void legacyNoteImagesMigrateToFilesAndCanRestart() throws Exception {
        var directory = java.nio.file.Files.createTempDirectory("note-migration-test-");
        var storage = new NoteImageStorage(directory.toString());
        store.jdbc.execute("DELETE FROM schema_migrations WHERE version=5");
        store.jdbc.execute("ALTER TABLE question_note_images DROP COLUMN file_path");
        store.jdbc.execute("ALTER TABLE question_note_images ADD COLUMN content BLOB NOT NULL");
        store.insert("question_notes", map("id", "note", "user_id", user, "question_id", qid, "note_text", "old note"));
        byte[] original = new byte[] {1, 2, 3, 4};
        store.insert("question_note_images", map("id", "legacy", "note_id", "note", "content", original));
        var migrator = new DatabaseMigrator(store.jdbc, storage);
        migrator.run(null);
        migrator.run(null);
        assertArrayEquals(original, java.nio.file.Files.readAllBytes(directory.resolve("legacy.png")));
        assertEquals("legacy.png", store.get("question_note_images", "legacy").get("filePath"));
        assertFalse(store.get("question_note_images", "legacy").containsKey("content"));
        assertThrows(IllegalArgumentException.class, () -> storage.resolve("../outside.png"));
        java.nio.file.Files.delete(directory.resolve("legacy.png"));
        java.nio.file.Files.delete(directory);
    }

    @AfterEach
    void close() {
        context.close();
    }

    String register(String name) {
        return auth.user("Bearer "
                + auth.authenticate(map("username", name, "password", "long-test-password"), true).get("token"));
    }

    Map<String, Object> start(String mode) {
        return service.start(user,
                map("requestKey", UUID.randomUUID().toString(), "certificationId", cert, "mode", mode));
    }

    Map<String, Object> request(boolean correct) {
        return map("requestKey", UUID.randomUUID().toString(), "questionId", qid, "contentHash",
                store.get("questions", qid).get("contentHash"), "durationMs", 1000, "answer",
                map("optionIds", List.of(correct ? "a" : "b")));
    }

    Map<String, Object> progress() {
        return store.rows("SELECT * FROM question_progress WHERE user_id=? AND question_id=?", user, qid).getFirst();
    }

    @Test
    void imageAnswersCanBeRevealedSelfAssessedAndReviewed() {
        store.executeUpdate("UPDATE questions SET type='hotspot', content_json=?, source_json=? WHERE id=?",
                write(map("stem", "Image question", "interaction", map(), "answer", map(), "explanation",
                        "![Answer](/answer.png)")),
                write(map("answerImageUrl", "/answer.png")), qid);
        String id = str(start("PRACTICE").get("id"));
        var question = service.question(user, id, qid);
        assertEquals(true, question.get("gradable"));
        assertEquals(true, question.get("selfAssessment"));
        assertEquals("![Answer](/answer.png)", question.get("selfAssessmentSolution"));
        var body = request(false);
        body.put("answer", map("selfCorrect", false));
        assertThrows(ApiError.class, () -> service.answer(user, id, body));
        body.put("answer", map("revealed", true, "selfCorrect", false));
        service.answer(user, id, body);
        service.answer(user, id, body);
        assertEquals("WRONG", progress().get("status"));
        assertEquals(1, progress().get("wrongCount"));
        var retry = request(true);
        retry.put("answer", map("revealed", true, "selfCorrect", true));
        service.answer(user, str(start("REVIEW").get("id")), retry);
        assertEquals("REVIEWING", progress().get("status"));
    }

    void answer(boolean correct) {
        service.answer(user, str(start("PRACTICE").get("id")), request(correct));
    }

    @Test
    void transitionsRetainAllHistoryAndExcludeMastered() {
        answer(true);
        assertEquals("CORRECT", progress().get("status"));
        answer(false);
        assertEquals("WRONG", progress().get("status"));
        answer(true);
        assertEquals("REVIEWING", progress().get("status"));
        answer(true);
        assertEquals("REVIEWING", progress().get("status"));
        answer(true);
        assertEquals("MASTERED", progress().get("status"));
        assertEquals(0, service.catalog(user, cert, "", true, 1).get("total"));
        answer(false);
        assertEquals("WRONG", progress().get("status"));
        assertEquals(0, progress().get("correctStreak"));
        assertEquals(2, progress().get("wrongCount"));
        assertEquals(6, store.count("SELECT COUNT(*) FROM answer_history"));
        assertEquals(1, store.count("SELECT COUNT(*) FROM question_progress"));
        assertEquals(0L, service.progress(other, cert, "").get("answeredQuestions"));
        assertEquals(1L, service.progress(user, cert, "").get("answeredQuestions"));
    }

    @Test
    void retriesAreIdempotentAndConflictingKeysFail() {
        var body = map("requestKey", UUID.randomUUID().toString(), "certificationId", cert);
        String id = str(service.start(user, body).get("id"));
        assertEquals(id, service.start(user, body).get("id"));
        var request = request(true);
        service.answer(user, id, request);
        service.answer(user, id, request);
        assertEquals(1, store.count("SELECT COUNT(*) FROM answer_history"));
        request.put("answer", map("optionIds", List.of("b")));
        assertThrows(ApiError.class, () -> service.answer(user, id, request));
        assertThrows(ApiError.class, () -> service.answer(user, id, request(false)));
        assertEquals(1, progress().get("correctCount"));
    }

    @Test
    void sessionOwnershipPauseResumeAndOptimisticConflict() {
        String id = str(start("PRACTICE").get("id"));
        assertThrows(ApiError.class, () -> service.session(other, id));
        assertThrows(ApiError.class, () -> service.question(other, id, qid));
        assertThrows(ApiError.class, () -> service.update(other, id, map("version", 0)));
        assertThrows(ApiError.class, () -> service.answer(other, id, request(true)));
        service.update(user, id,
                map("version", 0, "status", "PAUSED", "draft", map(qid, map("optionIds", List.of("b")))));
        assertThrows(ApiError.class, () -> service.answer(user, id, request(true)));
        assertThrows(ApiError.class, () -> service.update(user, id, map("version", 0, "status", "ACTIVE")));
        var resumed = service.update(user, id, map("version", 1, "status", "ACTIVE"));
        assertEquals(List.of("b"), obj(obj(resumed.get("draft")).get(qid)).get("optionIds"));
        service.answer(user, id, request(true));
        service.update(user, id, map("version", 3, "status", "COMPLETED"));
        assertThrows(ApiError.class, () -> service.answer(user, id, request(true)));
    }

    @Test
    void mockHidesFeedbackUntilCompletionAndNeverAcceptsClientScore() {
        String id = str(start("MOCK").get("id"));
        assertFalse(obj(service.question(user, id, qid).get("content")).containsKey("answer"));
        var request = request(false);
        request.put("correct", true);
        var result = service.answer(user, id, request);
        assertFalse(obj(list(result.get("history")).getFirst()).containsKey("correct"));
        assertFalse(obj(list(result.get("history")).getFirst()).containsKey("feedback"));
        assertFalse(result.containsKey("correctCount"));
        var completed = service.update(user, id, map("version", 1, "status", "COMPLETED"));
        assertEquals(0L, completed.get("correctCount"));
        assertEquals(false, obj(list(completed.get("history")).getFirst()).get("correct"));
    }

    @Test
    void parallelRetriesAndDifferentSessionsDoNotLoseCounts() throws Exception {
        String id = str(start("PRACTICE").get("id"));
        var request = request(false);
        try (var pool = Executors.newFixedThreadPool(4)) {
            var jobs = new ArrayList<Callable<Object>>();
            for (int i = 0; i < 4; i++)
                jobs.add(() -> service.answer(user, id, request));
            for (var f : pool.invokeAll(jobs))
                f.get();
            assertEquals(1, store.count("SELECT COUNT(*) FROM answer_history"));
            jobs.clear();
            for (int i = 0; i < 3; i++) {
                String sid = str(start("REVIEW").get("id"));
                jobs.add(() -> service.answer(user, sid, request(true)));
            }
            for (var f : pool.invokeAll(jobs))
                f.get();
        }
        assertEquals("MASTERED", progress().get("status"));
        assertEquals(3, progress().get("correctCount"));
    }

    @Test
    void failureRollsBackProgressAndQuestionChangesRejectStaleAnswer() {
        String id = str(start("PRACTICE").get("id"));
        var request = request(true);
        store.jdbc.execute("ALTER TABLE answer_history ADD CONSTRAINT reject_duration CHECK(duration_ms<1000)");
        assertThrows(Exception.class, () -> service.answer(user, id, request));
        assertEquals(0, store.count("SELECT COUNT(*) FROM question_progress"));
        assertEquals(0, store.count("SELECT COUNT(*) FROM answer_history"));
        assertEquals(0L, service.session(user, id).get("lockVersion"));
        store.executeUpdate("UPDATE questions SET content_hash='changed' WHERE id=?", qid);
        assertThrows(ApiError.class, () -> service.answer(user, id, request));
    }

    @Test
    void accountTokensPersistAndAreRevocable() {
        var login = auth.authenticate(map("username", "ALICE", "password", "long-test-password"), false);
        String token = "Bearer " + login.get("token");
        assertEquals(user, new LearnerAuthService(store).user(token));
        assertThrows(ApiError.class,
                () -> auth.authenticate(map("username", "alice", "password", "wrong-password"), false));
        auth.logout(token);
        assertThrows(ApiError.class, () -> auth.user(token));
        assertThrows(ApiError.class, () -> auth.user(null));
    }

    @Test
    void topicsFilterTheSameQuestionsWithoutDuplicatingProgress() {
        store.insert("topics", map("id", "topic", "certification_id", cert, "name", "Topic"));
        store.insert("question_topics", map("question_id", qid, "topic_id", "topic"));
        answer(false);
        assertEquals(1, service.catalog(user, cert, "topic", true, 1).get("total"));
        assertEquals(1L, service.progress(user, cert, "topic").get("answeredQuestions"));
        assertEquals(0, service.catalog(user, cert, "other-topic", true, 1).get("total"));
    }

    @Test
    void legacyImageAnswerQuestionsRemainInTheirDeck() {
        String legacyId = str(new QuestionService(store).create(map("certificationId", cert, "type", "hotspot",
                "content", map("stem", "Legacy image answer", "interaction", map(), "answer", map(),
                        "explanation", "![Answer](media://legacy-answer)")))
                .get("id"));
        var catalog = service.catalog(user, cert, "", false, 1);
        assertEquals(2, catalog.get("total"));
        assertTrue(list(catalog.get("items")).stream().anyMatch(item -> legacyId.equals(obj(item).get("id"))
                && Boolean.TRUE.equals(obj(item).get("gradable"))));
        var session = start("PRACTICE");
        assertEquals(2, list(session.get("questionIds")).size());
        assertTrue(list(session.get("questionIds")).contains(legacyId));
    }

    @Test
    void reviewDeckFiltersBeforeCollectingWrongQuestions() {
        store.executeUpdate("UPDATE questions SET external_id='TEST-0001' WHERE id=?", qid);
        for (int n = 2; n <= 51; n++) {
            String id = str(new QuestionService(store).create(map("certificationId", cert, "type", "single_choice",
                    "content", store.get("questions", qid).get("content"))).get("id"));
            store.executeUpdate("UPDATE questions SET external_id=? WHERE id=?", String.format("TEST-%04d", n), id);
        }
        var second = service.start(user,
                map("requestKey", UUID.randomUUID().toString(), "certificationId", cert, "offset", 50));
        String secondId = str(list(second.get("questionIds")).getFirst());
        var body = request(false);
        body.put("questionId", secondId);
        body.put("contentHash", store.get("questions", secondId).get("contentHash"));
        service.answer(user, str(second.get("id")), body);
        answer(false);
        var review = service.start(user, map("requestKey", UUID.randomUUID().toString(), "certificationId", cert,
                "mode", "REVIEW", "deckIndex", 1));
        assertEquals(List.of(secondId), review.get("questionIds"));
        var first = service.start(user, map("requestKey", UUID.randomUUID().toString(), "certificationId", cert, "mode",
                "REVIEW", "deckIndex", 0));
        assertEquals(List.of(qid), first.get("questionIds"));
    }

    @Test
    void secondDeckStartsAtQuestion51EvenWhenEarlierQuestionsAreNotGradable() {
        for (int number = 2; number <= 101; number++) {
            String id = String.format("question-%03d", number);
            store.insert("questions", map("id", id, "certification_id", cert, "type",
                    number % 3 == 0 ? "hotspot" : "single_choice",
                    "difficulty", "unknown", "language", "en", "status", "Draft", "schema_version", 1,
                    "content_json", write(map("stem", "Question " + number, "interaction", map(), "answer", map())),
                    "source_json", "{}", "tags_json", "[]", "media_ids_json", "[]", "validation_json", "[]",
                    "content_hash", "hash-" + number, "error_count", 0, "warning_count", 0, "missing_media_count", 0,
                    "duplicate_count", 0, "search_text", "Question " + number, "lock_version", 0, "external_id",
                    String.format("AZ104-%04d", number),
                    "created_at", "2026-01-01", "updated_at", "2026-01-01"));
        }
        store.executeUpdate("UPDATE questions SET external_id='AZ104-0001' WHERE id=?", qid);
        var deck2 = service.start(user,
                map("requestKey", UUID.randomUUID().toString(), "certificationId", cert, "offset", 50, "limit", 50));
        var ids = list(deck2.get("questionIds"));
        assertEquals("question-051", ids.getFirst());
        assertEquals("question-100", ids.getLast());
        assertEquals(50, ids.size());
    }

    @Test
    void archivedQuestionsKeepHistoricalTotalsAndConfiguredMasteryWorks() {
        answer(false);
        var configured = new LearningService(store, 1);
        var s = start("REVIEW");
        // Reuse the same real transaction manager for this alternate configuration.
        new org.springframework.transaction.support.TransactionTemplate(
                context.getBean(PlatformTransactionManager.class))
                .execute(status -> configured.answer(user, str(s.get("id")), request(true)));
        assertEquals("MASTERED", progress().get("status"));
        store.executeUpdate("UPDATE questions SET deleted_at='2026-12-02',status='Archived' WHERE id=?", qid);
        var totals = service.progress(user, cert, "");
        assertEquals(2L, totals.get("attempts"));
        assertEquals(0, totals.get("totalQuestions"));
        assertEquals(2, store.count("SELECT COUNT(*) FROM answer_history"));
    }
}
