package com.steve.ai.autonomy.skills;

import com.steve.ai.action.Task;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SkillBookTest {
    private static final List<Task> STEPS = List.of(
        new Task("gather", Map.of("resource", "wheat", "quantity", 3)),
        new Task("craft", Map.of("item", "bread", "quantity", 1)));

    private final SkillBook book = new SkillBook(3);

    @Test
    void isTrustedAfterThreeVerifiedSuccesses() {
        book.recordSuccess("bread", STEPS);
        book.recordSuccess("bread", STEPS);
        assertTrue(book.trusted("bread").isEmpty());
        book.recordSuccess("bread", STEPS);
        assertEquals("craft", book.trusted("bread").orElseThrow().get(1).getAction());
    }

    @Test
    void keepsTheShortestWayThatWorked() {
        List<Task> detour = List.of(STEPS.get(0), STEPS.get(0), STEPS.get(1));
        book.recordSuccess("bread", detour);
        book.recordSuccess("bread", STEPS);
        book.recordSuccess("bread", detour);
        assertEquals(2, book.trusted("bread").orElseThrow().size());
    }

    @Test
    void isDroppedAfterTwoFailuresInARow() {
        for (int i = 0; i < 3; i++) book.recordSuccess("bread", STEPS);
        book.recordFailure("bread");
        book.recordSuccess("bread", STEPS);
        book.recordFailure("bread");
        assertTrue(book.trusted("bread").isPresent());
        book.recordFailure("bread");
        assertTrue(book.trusted("bread").isEmpty());
    }

    @Test
    void refusesStepsThatOnlyWorkInOnePlaceOrForOnePlayer() {
        assertFalse(SkillBook.isReusable(List.of(new Task("pathfind", Map.of("x", 1, "y", 2, "z", 3)))));
        assertFalse(SkillBook.isReusable(List.of(new Task("give_item", Map.of("player", "Alex", "item", "bread")))));
        assertFalse(SkillBook.isReusable(List.of()));
        assertTrue(SkillBook.isReusable(STEPS));
    }

    @Test
    void forgetsTheLeastRecentlyUsedWhenFull() {
        for (String key : List.of("a", "b", "c")) book.recordSuccess(key, STEPS);
        book.recordSuccess("a", STEPS);
        book.recordSuccess("d", STEPS);
        assertEquals(3, book.size());
        book.recordSuccess("a", STEPS);
        assertTrue(book.trusted("a").isPresent(), "a was used recently and must survive");
    }

    @Test
    void survivesARestart() {
        for (int i = 0; i < 3; i++) book.recordSuccess("bread", STEPS);
        SkillBook loaded = new SkillBook(3);
        loaded.load(book.save());
        var steps = loaded.trusted("bread").orElseThrow();
        assertEquals("wheat", steps.get(0).getStringParameter("resource"));
        assertEquals(3, steps.get(0).getIntParameter("quantity", 0));
    }
}
