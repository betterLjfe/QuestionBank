package dev.questionbank.service;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

import org.springframework.beans.factory.annotation.Value;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import dev.questionbank.api.ApiError;
import dev.questionbank.persistence.Store;
import static dev.questionbank.support.Json.hash;
import static dev.questionbank.support.Json.list;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.number;
import static dev.questionbank.support.Json.obj;
import static dev.questionbank.support.Json.str;
import static dev.questionbank.support.Json.write;

@Service
public class LearningService {
    private final Store store;
    private final int mastery;
    private final AnswerGrader grader = new AnswerGrader();

    public LearningService(Store store, @Value("${app.learning.mastery-streak:3}") int mastery) {
        if (mastery < 1)
            throw new IllegalArgumentException("Mastery streak must be positive");
        this.store = store;
        this.mastery = mastery;
    }

    private void lock(String user) {
        store.rows("SELECT id FROM learner_users WHERE id=? FOR UPDATE", user);
    }

    private String now() {
        return Instant.now().toString();
    }

    private String key(Map<String, Object> body) {
        String key = str(body.get("requestKey"));
        if (!key.matches("[A-Za-z0-9_-]{8,80}"))
            throw new ApiError(422, "A requestKey of 8–80 characters is required.");
        return key;
    }

    private Map<String, Object> owned(String user, String id) {
        var rows = store.rows("SELECT * FROM practice_sessions WHERE id=? AND user_id=?", id, user);
        if (rows.isEmpty())
            throw new ApiError(404, "Session not found.");
        return rows.getFirst();
    }

    public List<Map<String, Object>> sessions(String user, int page) {
        return store.rows(
                "SELECT * FROM practice_sessions WHERE user_id=? ORDER BY updated_at DESC,id LIMIT 50 OFFSET ?", user,
                Math.max(0, page - 1) * 50);
    }

    public Map<String, Object> session(String user, String id) {
        var s = owned(user, id);
        var history = store.rows(
                "SELECT * FROM answer_history WHERE user_id=? AND session_id=? ORDER BY answered_at,id", user, id);
        boolean reveal = !"MOCK".equals(s.get("mode")) || "COMPLETED".equals(s.get("status"));
        if (!reveal)
            history.forEach(h -> {
                h.remove("correct");
                h.remove("feedback");
            });
        s.put("history", history);
        s.put("total", list(s.get("questionIds")).size());
        if (reveal)
            s.put("correctCount", history.stream().filter(h -> Boolean.TRUE.equals(h.get("correct"))).count());
        return s;
    }

    @Transactional
    public Map<String, Object> start(String user, Map<String, Object> body) {
        lock(user);
        String key = key(body), fingerprint = hash(body);
        var existing = store.rows("SELECT * FROM practice_sessions WHERE user_id=? AND request_key=?", user, key);
        if (!existing.isEmpty()) {
            if (!fingerprint.equals(existing.getFirst().get("requestHash")))
                throw new ApiError(409, "Request key already used with different parameters.");
            return session(user, str(existing.getFirst().get("id")));
        }
        String cert = str(body.get("certificationId")), topic = str(body.get("topicId")),
                mode = str(body.getOrDefault("mode", "PRACTICE"));
        if (!Set.of("PRACTICE", "REVIEW", "MOCK").contains(mode))
            throw new ApiError(422, "Invalid session mode.");
        var certification = store.get("certifications", cert);
        if (!Boolean.TRUE.equals(certification.get("active")))
            throw new ApiError(422, "Certification is inactive.");
        if (!topic.isBlank() && !cert.equals(store.get("topics", topic).get("certificationId")))
            throw new ApiError(422, "Topic does not belong to certification.");
        var candidates = questions(user, cert, topic, "REVIEW".equals(mode));
        if ("REVIEW".equals(mode) && body.containsKey("deckIndex")) {
            int deck = number(body.get("deckIndex"), -1);
            if (deck < 0)
                throw new ApiError(422, "Invalid deck index.");
            var all = questions(user, cert, topic, false);
            long from = (long) deck * 50;
            var deckIds = all.subList((int) Math.min(from, all.size()), (int) Math.min(from + 50, all.size()))
                    .stream().map(q -> str(q.get("id"))).collect(java.util.stream.Collectors.toSet());
            candidates = candidates.stream().filter(q -> deckIds.contains(str(q.get("id")))).toList();
        }
        // Preserve every question in its numeric deck. Legacy image-answer questions
        // are not auto-gradable yet, but must not disappear from the 609-question bank.
        List<String> ids = new ArrayList<>(candidates.stream().map(q -> str(q.get("id"))).toList());
        int offset = number(body.get("offset"), 0), limit = number(body.get("limit"), 50);
        if (offset < 0 || limit < 1 || limit > 500)
            throw new ApiError(422, "Invalid question range (maximum 500).");
        ids = new ArrayList<>(
                ids.subList(Math.min(offset, ids.size()), Math.min(ids.size(), Math.min(offset, ids.size()) + limit)));
        if (Boolean.TRUE.equals(body.get("random")))
            Collections.shuffle(ids);
        if (ids.isEmpty())
            throw new ApiError(422, "No questions match these filters.");
        String id = UUID.randomUUID().toString(), now = now();
        store.insert("practice_sessions",
                map("id", id, "user_id", user, "certification_id", cert, "topic_id", topic.isBlank() ? null : topic,
                        "mode", mode, "status", "ACTIVE", "question_ids_json", write(ids), "draft_json", "{}",
                        "request_key", key, "request_hash", fingerprint, "created_at", now, "updated_at", now));
        return session(user, id);
    }

    private List<Map<String, Object>> questions(String user, String cert, String topic, boolean review) {
        String sql = "SELECT q.*, COALESCE(p.status,'NEW') AS learning_status, COALESCE(p.wrong_count,0) AS wrong_count, COALESCE(p.correct_count,0) AS correct_count, COALESCE(p.correct_streak,0) AS correct_streak, p.last_answered_at FROM questions q LEFT JOIN question_progress p ON p.question_id=q.id AND p.user_id=? WHERE q.deleted_at IS NULL AND q.status<>'Archived'";
        List<Object> args = new ArrayList<>(List.of(user));
        if (!cert.isBlank()) {
            sql += " AND q.certification_id=?";
            args.add(cert);
        }
        if (!topic.isBlank()) {
            sql += " AND EXISTS(SELECT 1 FROM question_topics qt WHERE qt.question_id=q.id AND qt.topic_id=?)";
            args.add(topic);
        }
        if (review)
            sql += " AND p.status IN ('WRONG','REVIEWING')";
        var result = store.rows(sql + " ORDER BY q.external_id,q.id", args.toArray());
        // Preserve the existing learner's numeric suffix ordering (Q-2 before Q-10).
        result.sort(Comparator.<Map<String, Object>, java.math.BigInteger>comparing(q -> {
            String external = str(q.get("externalId"));
            var match = java.util.regex.Pattern.compile("-(\\d+)$").matcher(external);
            return match.find() ? new java.math.BigInteger(match.group(1)) : java.math.BigInteger.TEN.pow(100);
        }).thenComparing(q -> str(q.get("externalId"))).thenComparing(q -> str(q.get("id"))));
        return result;
    }

    public Map<String, Object> catalog(String user, String cert, String topic, boolean review, int page) {
        var all = questions(user, cert, topic, review);
        int from = Math.min(all.size(), Math.max(0, page - 1) * 50);
        return map("items",
                all.subList(from, Math.min(from + 50, all.size())).stream()
                        .map(q -> map("id", q.get("id"), "externalId", q.get("externalId"), "type", q.get("type"),
                                "stem", obj(q.get("content")).get("stem"), "status", q.get("learningStatus"),
                                "wrongCount", q.get("wrongCount"), "correctStreak", q.get("correctStreak"), "gradable",
                                (grader.gradable(q) || grader.selfAssessable(q))))
                        .toList(),
                "total", all.size(), "page", page, "pageSize", 50);
    }

    public Map<String, Object> progress(String user, String cert, String topic) {
        var qs = questions(user, cert, topic, false);
        String sql = "SELECT COUNT(*) AS attempts, COALESCE(SUM(CASE WHEN h.correct THEN 1 ELSE 0 END),0) AS correct, MAX(h.answered_at) AS last_answered_at FROM answer_history h JOIN questions q ON q.id=h.question_id WHERE h.user_id=?";
        List<Object> args = new ArrayList<>(List.of(user));
        if (!cert.isBlank()) {
            sql += " AND q.certification_id=?";
            args.add(cert);
        }
        if (!topic.isBlank()) {
            sql += " AND EXISTS(SELECT 1 FROM question_topics qt WHERE qt.question_id=q.id AND qt.topic_id=?)";
            args.add(topic);
        }
        var totals = store.rows(sql, args.toArray()).getFirst();
        long correct = ((Number) totals.get("correct")).longValue();
        long wrong = ((Number) totals.get("attempts")).longValue() - correct;
        long done = qs.stream().filter(q -> !"NEW".equals(q.get("learningStatus"))).count();
        return map("totalQuestions", qs.size(), "answeredQuestions", done, "attempts", correct + wrong, "correct",
                correct, "wrong", wrong,
                "accuracy", correct + wrong == 0 ? 0 : 100.0 * correct / (correct + wrong), "completion",
                qs.isEmpty() ? 0 : 100.0 * done / qs.size(),
                "reviewCount",
                qs.stream().filter(q -> Set.of("WRONG", "REVIEWING").contains(q.get("learningStatus"))).count(),
                "lastAnsweredAt", str(totals.get("lastAnsweredAt")), "masteryStreak", mastery);
    }

    public List<Map<String, Object>> topics(String cert) {
        return store.rows("SELECT * FROM topics WHERE certification_id=? ORDER BY name", cert);
    }

    public Map<String, Object> question(String user, String sessionId, String questionId) {
        var s = owned(user, sessionId);
        if (!list(s.get("questionIds")).contains(questionId))
            throw new ApiError(404, "Question not in session.");
        var q = store.get("questions", questionId);
        var c = new LinkedHashMap<>(obj(q.get("content")));
        c.remove("answer");
        c.remove("explanation");
        var out = map("id", q.get("id"), "type", q.get("type"), "externalId", q.get("externalId"), "content", c,
                "contentHash", q.get("contentHash"), "gradable", (grader.gradable(q) || grader.selfAssessable(q))
                        && q.get("deletedAt") == null && !"Archived".equals(q.get("status")));
        if (grader.selfAssessable(q)) {
            out.put("selfAssessment", true);
            out.put("selfAssessmentSolution", obj(q.get("content")).get("explanation"));
            out.put("answerImageUrl", obj(q.get("source")).get("answerImageUrl"));
        }
        if (q.get("scenarioId") != null)
            out.put("scenario", store.get("scenarios", str(q.get("scenarioId"))).get("content"));
        return out;
    }

    @Transactional
    public Map<String, Object> update(String user, String id, Map<String, Object> body) {
        lock(user);
        var s = owned(user, id);
        if ("COMPLETED".equals(s.get("status"))) {
            if ("COMPLETED".equals(body.get("status")))
                return session(user, id);
            throw new ApiError(409, "Session already completed.");
        }
        long version = ((Number) s.get("lockVersion")).longValue();
        if (!(body.get("version") instanceof Number n) || n.longValue() != version)
            throw new ApiError(409, "Session changed on another device. Reload it before continuing.");
        int index = number(body.get("currentIndex"), number(s.get("currentIndex"), 0));
        if (index < 0 || index >= list(s.get("questionIds")).size())
            throw new ApiError(422, "Invalid position.");
        String status = str(body.getOrDefault("status", s.get("status")));
        if (!Set.of("ACTIVE", "PAUSED", "COMPLETED").contains(status))
            throw new ApiError(422, "Invalid session status.");
        Object draft = body.getOrDefault("draft", s.get("draft"));
        if (!(draft instanceof Map<?, ?>) || write(draft).length() > 100000)
            throw new ApiError(422, "Invalid draft.");
        if ("MOCK".equals(s.get("mode")) && "COMPLETED".equals(status)) {
            store.update("practice_sessions", id, map("status", "ACTIVE"));
            for (Object questionId : list(s.get("questionIds"))) {
                String qid = str(questionId);
                var value = obj(obj(draft).get(qid));
                if (value.isEmpty() || store
                        .count("SELECT COUNT(*) FROM answer_history WHERE session_id=? AND question_id=?", id, qid) > 0)
                    continue;
                var q = store.get("questions", qid);
                if (q.get("deletedAt") != null || "Archived".equals(q.get("status")))
                    continue;
                if (grader.selfAssessable(q)) {
                    if (!Boolean.TRUE.equals(value.get("revealed")) || !(value.get("selfCorrect") instanceof Boolean))
                        continue;
                } else if (!grader.gradable(q))
                    continue;
                answer(user, id, map("requestKey", UUID.randomUUID().toString(), "questionId", qid,
                        "contentHash", q.get("contentHash"), "answer", value, "durationMs", 0));
            }
            version = ((Number) owned(user, id).get("lockVersion")).longValue();
        }
        store.updateLocked("practice_sessions", id, version, map("current_index", index, "draft_json", write(draft),
                "status", status, "updated_at", now(), "completed_at", "COMPLETED".equals(status) ? now() : null));
        return session(user, id);
    }

    @Transactional
    public Map<String, Object> answer(String user, String id, Map<String, Object> body) {
        lock(user);
        var s = owned(user, id);
        String key = key(body), fingerprint = hash(map("sessionId", id, "body", body));
        var retry = store.rows("SELECT * FROM answer_history WHERE user_id=? AND request_key=?", user, key);
        if (!retry.isEmpty()) {
            if (!fingerprint.equals(retry.getFirst().get("requestHash")))
                throw new ApiError(409, "Request key reused with different answer.");
            return session(user, id);
        }
        if (!"ACTIVE".equals(s.get("status")))
            throw new ApiError(409, "Resume the session before answering.");
        String qid = str(body.get("questionId"));
        if (!list(s.get("questionIds")).contains(qid))
            throw new ApiError(422, "Question not in session.");
        if (store.count("SELECT COUNT(*) FROM answer_history WHERE session_id=? AND question_id=?", id, qid) > 0)
            throw new ApiError(409, "Question already answered in this session.");
        var q = store.get("questions", qid);
        if (q.get("deletedAt") != null || "Archived".equals(q.get("status")))
            throw new ApiError(409, "Question is no longer available.");
        if (!Objects.equals(q.get("contentHash"), body.get("contentHash")))
            throw new ApiError(409, "Question changed. Reload before answering.");
        if (!(body.get("durationMs") instanceof Number duration) || duration.longValue() < 0
                || duration.longValue() > 604800000L)
            throw new ApiError(422, "Invalid answer duration.");
        if (!(body.get("answer") instanceof Map<?, ?>) || write(body.get("answer")).length() > 100000)
            throw new ApiError(422, "Invalid answer.");
        boolean correct = grader.grade(q, obj(body.get("answer")));
        var ps = store.rows("SELECT * FROM question_progress WHERE user_id=? AND question_id=?", user, qid);
        var p = ps.isEmpty() ? map() : ps.getFirst();
        int wrong = number(p.get("wrongCount"), 0) + (correct ? 0 : 1),
                streak = correct ? number(p.get("correctStreak"), 0) + 1 : 0;
        String status = !correct ? "WRONG" : wrong == 0 ? "CORRECT" : streak >= mastery ? "MASTERED" : "REVIEWING";
        String time = now();
        if (ps.isEmpty())
            store.insert("question_progress",
                    map("user_id", user, "question_id", qid, "status", status, "correct_count", correct ? 1 : 0,
                            "wrong_count", wrong, "correct_streak", streak, "last_answered_at", time));
        else
            store.executeUpdate(
                    "UPDATE question_progress SET status=?,correct_count=correct_count+?,wrong_count=?,correct_streak=?,last_answered_at=? WHERE user_id=? AND question_id=?",
                    status, correct ? 1 : 0, wrong, streak, time, user, qid);
        var c = obj(q.get("content"));
        store.insert("answer_history",
                map("id", UUID.randomUUID().toString(), "user_id", user, "question_id", qid, "session_id", id,
                        "answer_json", write(body.get("answer")), "correct", correct, "duration_ms",
                        duration.longValue(), "answered_at", time, "request_key", key, "request_hash", fingerprint,
                        "question_hash", q.get("contentHash"), "feedback_json",
                        write(map("answer", c.get("answer"), "explanation", c.get("explanation"), "status", status))));
        store.executeUpdate("UPDATE practice_sessions SET updated_at=?,lock_version=lock_version+1 WHERE id=?", time,
                id);
        return session(user, id);
    }
}
