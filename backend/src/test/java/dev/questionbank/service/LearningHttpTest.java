package dev.questionbank.service;

import dev.questionbank.Application;
import dev.questionbank.persistence.Store;
import static dev.questionbank.support.Json.*;
import static org.junit.jupiter.api.Assertions.*;
import java.net.URI;
import java.net.http.*;
import java.util.*;
import org.junit.jupiter.api.Test;
import org.springframework.boot.SpringApplication;

class LearningHttpTest {
    final HttpClient client = HttpClient.newHttpClient();
    String base;

    HttpResponse<String> call(String method, String path, String token, Object body) throws Exception {
        var request = HttpRequest.newBuilder(URI.create(base + path)).header("Content-Type", "application/json");
        if (token != null)
            request.header("Authorization", "Bearer " + token);
        return client.send(
                request.method(method,
                        body == null ? HttpRequest.BodyPublishers.noBody()
                                : HttpRequest.BodyPublishers.ofString(write(body)))
                        .build(),
                HttpResponse.BodyHandlers.ofString());
    }

    @Test
    void realHttpAuthenticationAndCrossDeviceResume() throws Exception {
        try (var context = SpringApplication.run(Application.class, "--server.port=0",
                "--spring.datasource.url=jdbc:h2:mem:http-" + UUID.randomUUID(), "--spring.main.banner-mode=off",
                "--logging.level.root=ERROR")) {
            base = "http://127.0.0.1:" + context.getEnvironment().getProperty("local.server.port") + "/api/v1";
            assertEquals(401, call("GET", "/auth/session", null, null).statusCode());
            assertEquals(401, call("GET", "/auth/session", "stale-token", null).statusCode());
            var unauthorized = call("POST", "/questions", null, map());
            assertEquals(401, unauthorized.statusCode());
            assertEquals("Yêu cầu đăng nhập quản trị.", obj(read(unauthorized.body())).get("message"));
            var adminAuth = context.getBean(dev.questionbank.auth.AuthService.class);
            String adminToken = adminAuth.login(context.getEnvironment().getProperty("app.admin.username"),
                    context.getEnvironment().getProperty("app.admin.password"));
            assertNotNull(adminToken);
            assertEquals(200, call("GET", "/auth/session", adminToken, null).statusCode());
            adminAuth.logout(adminToken);
            assertEquals(401, call("GET", "/auth/session", adminToken, null).statusCode());
            var store = context.getBean(Store.class);
            String cert = UUID.randomUUID().toString();
            store.insert("certifications",
                    map("id", cert, "provider", "test", "code", "HTTP", "name", "HTTP Test", "description", "",
                            "version", "1", "categories_json", "[]", "active", true, "created_at", "2026-01-01",
                            "updated_at", "2026-01-01"));
            String qid = str(context.getBean(QuestionService.class)
                    .create(map("certificationId", cert, "type", "single_choice", "content",
                            map("stem", "Test?", "interaction",
                                    map("options",
                                            List.of(map("id", "a", "content", "A"), map("id", "b", "content", "B"))),
                                    "answer", map("optionIds", List.of("a")))))
                    .get("id"));
            assertEquals(401, call("GET", "/learning/progress", null, null).statusCode());
            String token = str(obj(read(
                    call("POST", "/learning/register", null, map("username", "http-user", "password", "long-password"))
                            .body()))
                    .get("token"));
            assertFalse(token.isBlank());
            assertEquals(401, call("POST", "/questions", token, map()).statusCode());
            var start = call("POST", "/learning/sessions", token,
                    map("requestKey", UUID.randomUUID().toString(), "certificationId", cert));
            assertEquals(200, start.statusCode(), start.body());
            String id = str(obj(read(start.body())).get("id"));
            var q = obj(read(call("GET", "/learning/sessions/" + id + "/questions/" + qid, token, null).body()));
            assertFalse(obj(q.get("content")).containsKey("answer"));
            var body = map("requestKey", UUID.randomUUID().toString(), "questionId", qid, "contentHash",
                    q.get("contentHash"), "answer", map("optionIds", List.of("b")), "durationMs", 1200);
            assertEquals(200, call("POST", "/learning/sessions/" + id + "/answers", token, body).statusCode());
            assertEquals(200, call("POST", "/learning/sessions/" + id + "/answers", token, body).statusCode());
            String notePath = "/learning/sessions/" + id + "/questions/" + qid + "/note";
            assertEquals(200, call("GET", notePath, token, null).statusCode());
            String boundary = "note-test-boundary";
            String multipart = "--" + boundary + "\r\nContent-Disposition: form-data; name=\"text\"\r\n\r\nHTTP note\r\n--" + boundary
                    + "\r\nContent-Disposition: form-data; name=\"version\"\r\n\r\n0\r\n--" + boundary + "--\r\n";
            var noteResponse = client.send(HttpRequest.newBuilder(URI.create(base + notePath))
                    .header("Authorization","Bearer " + token).header("Content-Type","multipart/form-data; boundary=" + boundary)
                    .PUT(HttpRequest.BodyPublishers.ofString(multipart)).build(),HttpResponse.BodyHandlers.ofString());
            assertEquals(200,noteResponse.statusCode(),noteResponse.body());
            assertEquals("HTTP note",obj(read(noteResponse.body())).get("noteText"));
            assertEquals(200, call("PATCH", "/learning/sessions/" + id, token, map("version", 1, "status", "PAUSED"))
                    .statusCode());
            String device2 = str(obj(read(
                    call("POST", "/learning/login", null, map("username", "http-user", "password", "long-password"))
                            .body()))
                    .get("token"));
            var resumed = obj(read(call("GET", "/learning/sessions/" + id, device2, null).body()));
            assertEquals("PAUSED", resumed.get("status"));
            assertEquals(1, list(resumed.get("history")).size());
            String other = str(obj(read(
                    call("POST", "/learning/register", null, map("username", "http-other", "password", "long-password"))
                            .body()))
                    .get("token"));
            assertEquals(404, call("GET", "/learning/sessions/" + id, other, null).statusCode());
            assertEquals(401, call("GET", "/learning/sessions/" + id, null, null).statusCode());
            String deletionToken = adminAuth.login(context.getEnvironment().getProperty("app.admin.username"),
                    context.getEnvironment().getProperty("app.admin.password"));
            var mock = obj(read(call("POST", "/learning/sessions", token, map("requestKey", UUID.randomUUID().toString(),
                    "certificationId", cert, "mode", "MOCK")).body()));
            String mockId = str(mock.get("id"));
            var savedMock = obj(read(call("PATCH", "/learning/sessions/" + mockId, token,
                    map("version", mock.get("lockVersion"), "draft", map(qid, map("optionIds", List.of("b"))))).body()));
            assertTrue(list(savedMock.get("history")).isEmpty());
            assertFalse(savedMock.containsKey("correctCount"));
            var finishedMockResponse = call("PATCH", "/learning/sessions/" + mockId, token,
                    map("version", savedMock.get("lockVersion"), "status", "COMPLETED", "draft", map(qid, map("optionIds", List.of("a")))));
            assertEquals(200, finishedMockResponse.statusCode(), finishedMockResponse.body());
            var finishedMock = obj(read(finishedMockResponse.body()));
            assertEquals(1, ((Number) finishedMock.get("correctCount")).intValue());
            assertEquals(1, list(finishedMock.get("history")).size());
            assertEquals(409, call("DELETE", "/certifications/" + cert, deletionToken, null).statusCode());
            assertEquals(1, store.count("SELECT COUNT(*) FROM answer_history WHERE session_id=?", id));
            assertEquals(1, store.count("SELECT COUNT(*) FROM question_progress WHERE question_id=?", qid));
            store.update("questions", qid, map("deleted_at", "2026-12-05"));
            String scenario = UUID.randomUUID().toString();
            store.insert("scenarios", map("id", scenario, "certification_id", cert, "title", "Leftover",
                    "kind", "case_study", "content_json", "{}", "navigation_policy_json", "{}",
                    "media_ids_json", "[]", "content_hash", "test", "created_at", "2026-12-05", "updated_at", "2026-12-05"));
            store.update("questions", qid, map("scenario_id", scenario, "position", 0));
            String parentTopic = UUID.randomUUID().toString(), childTopic = UUID.randomUUID().toString();
            store.insert("topics", map("id", parentTopic, "certification_id", cert, "name", "Parent"));
            store.insert("topics", map("id", childTopic, "certification_id", cert, "name", "Child", "parent_id", parentTopic));
            store.insert("question_topics", map("question_id", qid, "topic_id", childTopic));
            store.update("practice_sessions", id, map("topic_id", childTopic));
            var deleted = call("DELETE", "/certifications/" + cert, deletionToken, null);
            assertEquals(200, deleted.statusCode(), deleted.body());
            assertEquals(0, store.count("SELECT COUNT(*) FROM certifications WHERE id=?", cert));
            assertEquals(0, store.count("SELECT COUNT(*) FROM scenarios WHERE certification_id=?", cert));
            assertEquals(0, store.count("SELECT COUNT(*) FROM topics WHERE certification_id=?", cert));
            assertEquals(0, store.count("SELECT COUNT(*) FROM questions WHERE id=?", qid));
            assertEquals(0, store.count("SELECT COUNT(*) FROM practice_sessions WHERE id=?", id));
            assertEquals(0, store.count("SELECT COUNT(*) FROM answer_history WHERE session_id=?", id));
            assertEquals(0, store.count("SELECT COUNT(*) FROM question_progress WHERE question_id=?", qid));
        }
    }
}
