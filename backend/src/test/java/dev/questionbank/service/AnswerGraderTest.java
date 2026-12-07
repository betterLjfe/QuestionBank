package dev.questionbank.service;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import org.junit.jupiter.api.Test;

import dev.questionbank.api.ApiError;
import static dev.questionbank.support.Json.map;
import static dev.questionbank.support.Json.obj;

class AnswerGraderTest {
    final AnswerGrader grader = new AnswerGrader();

    Map<String, Object> item(String id) {
        return map("id", id, "content", id);
    }

    Map<String, Object> q(String type, Map<String, Object> interaction, Map<String, Object> answer) {
        return map("type", type, "content",
                map("stem", "Question {{s}}", "interaction", interaction, "answer", answer));
    }

    void check(Map<String, Object> q, Map<String, Object> correct, Map<String, Object> wrong) {
        assertTrue(grader.gradable(q));
        assertTrue(grader.grade(q, correct));
        assertFalse(grader.grade(q, wrong));
        assertFalse(grader.grade(q, map()));
    }

    @Test
    void choicesAreSetsButDuplicatesAndPartialAnswersFail() {
        var options = map("options", List.of(item("a"), item("b"), item("c")));
        check(q("single_choice", options, map("optionIds", List.of("a"))), map("optionIds", List.of("a")),
                map("optionIds", List.of("b")));
        var multiple = q("multiple_choice", options, map("optionIds", List.of("a", "b")));
        check(multiple, map("optionIds", List.of("b", "a")), map("optionIds", List.of("a")));
        assertFalse(grader.grade(multiple, map("optionIds", List.of("a", "a"))));
    }

    @Test
    void booleansMustBeCompleteAndTyped() {
        for (String type : List.of("yes_no", "true_false"))
            check(q(type, map("statements", List.of(item("s"))), map("values", map("s", true))),
                    map("values", map("s", true)), map("values", map("s", "true")));
    }

    @Test
    void orderingIsOrderSensitive() {
        check(q("ordering", map("items", List.of(item("a"), item("b"))), map("orderedIds", List.of("a", "b"))),
                map("orderedIds", List.of("a", "b")), map("orderedIds", List.of("b", "a")));
    }

    @Test
    void pairAndPlacementOrderDoesNotMatter() {
        var pairs = List.of(map("leftId", "a", "rightId", "x"), map("leftId", "b", "rightId", "y"));
        check(q("matching",
                map("leftItems", List.of(item("a"), item("b")), "rightItems", List.of(item("x"), item("y"))),
                map("pairs", pairs)), map("pairs", pairs.reversed()), map("pairs", List.of(pairs.getFirst())));
        var placements = List.of(map("itemId", "a", "targetId", "x"), map("itemId", "a", "targetId", "y"));
        check(q("drag_drop",
                map("items", List.of(item("a")), "targets", List.of(item("x"), item("y")), "allowReuse", true),
                map("placements", placements)), map("placements", placements.reversed()),
                map("placements", List.of(placements.getFirst(), placements.getFirst())));
    }

    @Test
    void dropdownAndBlankAlternatives() {
        check(q("dropdown", map("slots", List.of(map("id", "s", "options", List.of(item("a"), item("b"))))),
                map("selections", map("s", "a"))), map("selections", map("s", "a")), map("selections", map("s", "b")));
        var blank = q("fill_blank", map("blanks", List.of(map("id", "s")), "caseSensitive", false),
                map("acceptedValues", map("s", List.of("Azure", "Microsoft Azure"))));
        check(blank, map("values", map("s", " azure ")), map("values", map("s", "AWS")));
        obj(obj(blank.get("content")).get("interaction")).put("caseSensitive", true);
        assertFalse(grader.grade(blank, map("values", map("s", "azure"))));
    }

    @Test
    void hotspotUsesOneToOneMatchingEvenForOverlappingRegions() {
        var hotspot = q("hotspot", map("mediaVersionId", "image"),
                map("regions", List.of(map("x", 0.0, "y", 0.0, "width", 0.8, "height", 0.8),
                        map("x", 0.0, "y", 0.0, "width", 0.2, "height", 0.2))));
        check(hotspot, map("points", List.of(map("x", 0.1, "y", 0.1), map("x", 0.7, "y", 0.7))),
                map("points", List.of(map("x", 0.7, "y", 0.7), map("x", 0.7, "y", 0.7))));
        assertFalse(
                grader.grade(hotspot, map("points", List.of(map("x", Double.NaN, "y", 0.1), map("x", 0.1, "y", 0.1)))));
    }

    @Test
    void missingStructuredAnswerCannotBeSelfGraded() {
        var question = q("hotspot", map(), map());
        assertFalse(grader.gradable(question));
        assertThrows(ApiError.class, () -> grader.grade(question, map("correct", true)));
    }
}
