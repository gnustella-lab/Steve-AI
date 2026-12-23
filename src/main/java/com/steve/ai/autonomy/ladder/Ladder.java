package com.steve.ai.autonomy.ladder;

import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/** Chooses the long-term goal: the shallowest advancement whose way there is already done. */
public final class Ladder {
    private Ladder() {
    }

    public static Optional<Rung> next(Collection<Rung> rungs, Set<String> done, Set<String> excluded) {
        Map<String, Rung> byId = new HashMap<>();
        rungs.forEach(rung -> byId.put(rung.id(), rung));
        return rungs.stream()
            .filter(rung -> rung.isSupported() && !done.contains(rung.id()) && !excluded.contains(rung.id()))
            .filter(rung -> isReachable(rung, byId, done))
            .min(Comparator.comparingInt(Rung::depth)
                .thenComparingInt(rung -> ItemPlanner.effort(rung.cheapestItem()))
                .thenComparing(Rung::id));
    }

    /** Steps over parents that Steve cannot check; the nearest one he can check must be done. */
    private static boolean isReachable(Rung rung, Map<String, Rung> byId, Set<String> done) {
        Rung parent = byId.get(rung.parent());
        for (int steps = 0; parent != null && steps < byId.size(); steps++) {
            if (parent.isSupported()) return done.contains(parent.id());
            parent = byId.get(parent.parent());
        }
        return true;
    }
}
