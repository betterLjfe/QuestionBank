package dev.questionbank.service;

import dev.questionbank.support.Json;

import java.util.*;
import static dev.questionbank.support.Json.*;

public class QuestionValidator {
    public static final Set<String> TYPES = Set.of("single_choice", "multiple_choice", "yes_no", "true_false",
            "matching", "ordering", "drag_drop", "hotspot", "dropdown", "fill_blank");

    public List<Map<String, Object>> validate(Map<String, Object> q) {
        List<Map<String, Object>> issues = new ArrayList<>();
        var c = obj(q.get("content"));
        var interaction = obj(c.get("interaction"));
        var answer = obj(c.get("answer"));
        String type = str(q.get("type"));
        if (!TYPES.contains(type))
            issue(issues, "INVALID_TYPE", "error", "type", "Loại câu hỏi không hợp lệ.");
        if (text(c.get("stem")).isBlank())
            issue(issues, "MISSING_CONTENT", "error", "content.stem", "Cần nội dung câu hỏi.");
        if (text(c.get("explanation")).isBlank())
            issue(issues, "MISSING_EXPLANATION", "warning", "content.explanation", "Chưa có giải thích đáp án.");
        if (str(obj(q.get("source")).get("uri")).isBlank() && str(obj(q.get("source")).get("name")).isBlank())
            issue(issues, "MISSING_SOURCE", "warning", "source", "Chưa khai báo nguồn.");
        switch (type) {
            case "single_choice", "multiple_choice" -> {
                var ids = items(interaction.get("options"), "content.interaction.options", issues);
                var selected = strings(answer.get("optionIds"));
                if (ids.size() < 2)
                    issue(issues, "MISSING_OPTIONS", "error", "content.interaction.options", "Cần ít nhất 2 lựa chọn.");
                int min = type.equals("single_choice") ? 1 : number(interaction.get("minSelections"), 1);
                int max = type.equals("single_choice") ? 1 : number(interaction.get("maxSelections"), ids.size());
                if (min < 1 || max < min || max > ids.size() || selected.size() < min || selected.size() > max
                        || new HashSet<>(selected).size() != selected.size() || !ids.containsAll(selected))
                    invalid(issues);
            }
            case "yes_no", "true_false" -> {
                var ids = items(interaction.get("statements"), "content.interaction.statements", issues);
                var values = obj(answer.get("values"));
                if (ids.isEmpty() || !values.keySet().equals(ids)
                        || values.values().stream().anyMatch(v -> !(v instanceof Boolean)))
                    invalid(issues);
            }
            case "ordering" -> {
                var ids = items(interaction.get("items"), "content.interaction.items", issues);
                var order = strings(answer.get("orderedIds"));
                if (ids.size() < 2 || order.size() != ids.size() || !new HashSet<>(order).equals(ids))
                    invalid(issues);
            }
            case "matching", "drag_drop" -> {
                boolean drag = type.equals("drag_drop");
                var left = items(interaction.get(drag ? "items" : "leftItems"), "content.interaction.items", issues);
                var right = items(interaction.get(drag ? "targets" : "rightItems"), "content.interaction.targets",
                        issues);
                var pairs = list(answer.get(drag ? "placements" : "pairs"));
                Set<String> seen = new HashSet<>(), used = new HashSet<>();
                if (left.isEmpty() || right.isEmpty() || pairs.isEmpty())
                    invalid(issues);
                Map<String, Integer> counts = new HashMap<>();
                for (Object p : pairs) {
                    var pair = obj(p);
                    String a = str(pair.get(drag ? "itemId" : "leftId")),
                            b = str(pair.get(drag ? "targetId" : "rightId"));
                    boolean reuse = drag && Boolean.TRUE.equals(interaction.get("allowReuse"));
                    if (!left.contains(a) || !right.contains(b) || !seen.add(a + ":" + b) || (!reuse && !used.add(a)))
                        invalid(issues);
                    counts.merge(b, 1, Integer::sum);
                }
                if (!drag) {
                    if (used.size() != left.size())
                        invalid(issues);
                    if (!"many_to_one".equals(interaction.get("cardinality"))
                            && counts.values().stream().anyMatch(n -> n > 1))
                        invalid(issues);
                } else
                    for (Object t : list(interaction.get("targets"))) {
                        var target = obj(t);
                        int cap = number(target.get("capacity"), 1);
                        if (cap < 1 || counts.getOrDefault(str(target.get("id")), 0) > cap)
                            invalid(issues);
                    }
            }
            case "dropdown", "fill_blank" -> {
                boolean dropdown = type.equals("dropdown");
                var slots = list(interaction.get(dropdown ? "slots" : "blanks"));
                Set<String> ids = new HashSet<>();
                var values = obj(answer.get(dropdown ? "selections" : "acceptedValues"));
                if (slots.isEmpty())
                    invalid(issues);
                for (Object s : slots) {
                    var slot = obj(s);
                    String id = str(slot.get("id"));
                    if (id.isBlank() || !ids.add(id) || !text(c.get("stem")).contains("{{" + id + "}}"))
                        invalid(issues);
                    if (dropdown) {
                        var options = items(slot.get("options"), "content.interaction.slots", issues);
                        if (options.isEmpty() || !options.contains(str(values.get(id))))
                            invalid(issues);
                    } else {
                        var accepted = strings(values.get(id));
                        if (accepted.isEmpty() || accepted.stream().anyMatch(String::isBlank))
                            invalid(issues);
                    }
                }
                if (!values.keySet().equals(ids))
                    invalid(issues);
            }
            case "hotspot" -> {
                if (str(interaction.get("mediaVersionId")).isBlank())
                    issue(issues, "MISSING_MEDIA", "error", "content.interaction.mediaVersionId", "Chọn ảnh hotspot.");
                var regions = list(answer.get("regions"));
                if (regions.isEmpty())
                    invalid(issues);
                for (Object r : regions) {
                    var region = obj(r);
                    double x = decimal(region.get("x")), y = decimal(region.get("y")), w = decimal(region.get("width")),
                            h = decimal(region.get("height"));
                    if (x < 0 || y < 0 || w <= 0 || h <= 0 || x + w > 1 || y + h > 1)
                        invalid(issues);
                }
            }
            default -> {
            }
        }
        return issues;
    }

    private double decimal(Object v) {
        return v instanceof Number n ? n.doubleValue() : -1;
    }

    public static String text(Object v) {
        return v instanceof String s ? s : str(obj(v).get("text"));
    }

    public static List<String> strings(Object value) {
        return list(value).stream().map(Json::str).toList();
    }

    private Set<String> items(Object value, String path, List<Map<String, Object>> issues) {
        Set<String> ids = new LinkedHashSet<>();
        for (Object o : list(value)) {
            var item = obj(o);
            String id = str(item.get("id"));
            if (id.isBlank() || !ids.add(id) || text(item.get("content")).isBlank())
                issue(issues, "INVALID_OPTIONS", "error", path, "ID phải duy nhất, nội dung không được trống.");
        }
        return ids;
    }

    private void invalid(List<Map<String, Object>> issues) {
        if (issues.stream().noneMatch(i -> i.get("code").equals("INVALID_ANSWER")))
            issue(issues, "INVALID_ANSWER", "error", "content.answer",
                    "Đáp án chưa đầy đủ hoặc không khớp cấu trúc câu hỏi.");
    }

    public static void issue(List<Map<String, Object>> issues, String code, String severity, String path,
            String message) {
        issues.add(map("code", code, "severity", severity, "jsonPath", path, "message", message));
    }
}
