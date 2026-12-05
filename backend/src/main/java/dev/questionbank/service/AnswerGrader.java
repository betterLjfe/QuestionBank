package dev.questionbank.service;

import dev.questionbank.api.ApiError;
import static dev.questionbank.support.Json.*;
import java.util.*;

/**
 * Grades structured answers and explicitly supported legacy image
 * self-assessments.
 */
public class AnswerGrader {
    public boolean selfAssessable(Map<String, Object> q) {
        if (gradable(q) || !Set.of("hotspot", "drag_drop").contains(str(q.get("type"))))
            return false;
        var explanation = obj(q.get("content")).get("explanation");
        String text = explanation instanceof String ? str(explanation) : str(obj(explanation).get("text"));
        return !str(obj(q.get("source")).get("answerImageUrl")).isBlank() || text.contains("![")
                || text.contains("<img ");
    }

    public boolean gradable(Map<String, Object> q) {
        return new QuestionValidator().validate(q).stream().noneMatch(i -> "error".equals(i.get("severity")));
    }

    public boolean grade(Map<String, Object> q, Map<String, Object> submitted) {
        if (selfAssessable(q)) {
            if (!Boolean.TRUE.equals(submitted.get("revealed")) || !(submitted.get("selfCorrect") instanceof Boolean))
                throw new ApiError(422, "Reveal the image answer and select your self-assessment.");
            return (Boolean) submitted.get("selfCorrect");
        }
        if (!gradable(q))
            throw new ApiError(422, "Question needs a valid structured answer before it can be graded.");
        var content = obj(q.get("content"));
        var expected = obj(content.get("answer"));
        String type = str(q.get("type"));
        return switch (type) {
            case "single_choice", "multiple_choice" -> sameSet(expected.get("optionIds"), submitted.get("optionIds"));
            case "yes_no", "true_false" -> expected.get("values").equals(submitted.get("values"));
            case "ordering" -> expected.get("orderedIds").equals(submitted.get("orderedIds"));
            case "matching" -> sameSet(expected.get("pairs"), submitted.get("pairs"));
            case "drag_drop" -> sameSet(expected.get("placements"), submitted.get("placements"));
            case "dropdown" -> expected.get("selections").equals(submitted.get("selections"));
            case "fill_blank" -> {
                var values = obj(submitted.get("values"));
                var accepted = obj(expected.get("acceptedValues"));
                boolean sensitive = !Boolean.FALSE.equals(obj(content.get("interaction")).get("caseSensitive"));
                yield values.keySet().equals(accepted.keySet()) && accepted.entrySet().stream()
                        .allMatch(e -> values.get(e.getKey()) instanceof String actual && list(e.getValue()).stream()
                                .anyMatch(v -> sensitive ? str(v).trim().equals(actual.trim())
                                        : str(v).trim().equalsIgnoreCase(actual.trim())));
            }
            case "hotspot" -> matchPoints(list(expected.get("regions")), list(submitted.get("points")));
            default -> throw new ApiError(422, "Unsupported question type.");
        };
    }

    private boolean sameSet(Object a, Object b) {
        return b instanceof List<?> && list(a).size() == list(b).size()
                && new HashSet<>(list(a)).equals(new HashSet<>(list(b)));
    }

    private boolean matchPoints(List<Object> regions, List<Object> points) {
        if (regions.size() != points.size())
            return false;
        int[] matches = new int[regions.size()];
        Arrays.fill(matches, -1);
        for (int p = 0; p < points.size(); p++)
            if (!assign(p, points, regions, matches, new boolean[regions.size()]))
                return false;
        return true;
    }

    private boolean assign(int p, List<Object> points, List<Object> regions, int[] matches, boolean[] seen) {
        for (int r = 0; r < regions.size(); r++)
            if (!seen[r] && inside(obj(points.get(p)), obj(regions.get(r)))) {
                seen[r] = true;
                if (matches[r] < 0 || assign(matches[r], points, regions, matches, seen)) {
                    matches[r] = p;
                    return true;
                }
            }
        return false;
    }

    private boolean inside(Map<String, Object> p, Map<String, Object> r) {
        if (!(p.get("x") instanceof Number x) || !(p.get("y") instanceof Number y))
            return false;
        double px = x.doubleValue(), py = y.doubleValue();
        double rx = ((Number) r.get("x")).doubleValue(), ry = ((Number) r.get("y")).doubleValue();
        return Double.isFinite(px) && Double.isFinite(py) && px >= rx && py >= ry
                && px <= rx + ((Number) r.get("width")).doubleValue()
                && py <= ry + ((Number) r.get("height")).doubleValue();
    }
}
