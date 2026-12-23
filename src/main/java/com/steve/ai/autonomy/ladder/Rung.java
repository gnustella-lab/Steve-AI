package com.steve.ai.autonomy.ladder;

import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * One advancement, reduced to the items that satisfy it.
 *
 * @param clauses every clause needs one of its items; empty when Steve cannot check the advancement
 */
public record Rung(String id, String parent, int depth, List<List<String>> clauses) {
    public Rung {
        clauses = clauses.stream().map(List::copyOf).toList();
    }

    /** True when each requirement has an item that Steve knows how to get. */
    public boolean isSupported() {
        return !clauses.isEmpty() && clauses.stream().allMatch(clause -> clause.stream().anyMatch(ItemPlanner::supports));
    }

    public String cheapestItem() {
        return cheapestItem(item -> false);
    }

    /** The easiest item of the first requirement that is still unmet, or null. */
    public String cheapestItem(Predicate<String> isCarried) {
        return clauses.stream().filter(clause -> clause.stream().noneMatch(isCarried))
            .findFirst().flatMap(clause -> clause.stream().filter(ItemPlanner::supports)
                .min(Comparator.comparingInt(ItemPlanner::effort)))
            .orElse(null);
    }
}
