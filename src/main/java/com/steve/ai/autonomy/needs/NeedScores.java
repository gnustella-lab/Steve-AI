package com.steve.ai.autonomy.needs;

import java.util.EnumMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.stream.Collectors;

/** Five bars from 0 (critical) to 100 (satisfied), computed without the LLM. */
public final class NeedScores {
    private static final int FULL_LARDER_NUTRITION = 40;
    // Without a pickaxe the other two parts add up to 35, which is below the default low mark.
    private static final int PICKAXE_WEIGHT = 65;
    private static final int WEAPON_WEIGHT = 20;
    private static final int ARMOR_WEIGHT = 15;

    private final Map<Need, Integer> scores;

    private NeedScores(Map<Need, Integer> scores) {
        this.scores = scores;
    }

    public static NeedScores of(NeedReadings readings) {
        Map<Need, Integer> scores = new EnumMap<>(Need.class);
        scores.put(Need.HEALTH, percent(readings.health(), readings.maxHealth()));
        scores.put(Need.FOOD, percent(readings.carriedNutrition(), FULL_LARDER_NUTRITION));
        scores.put(Need.SHELTER, readings.night() && !readings.covered() ? 0 : 100);
        scores.put(Need.KIT, percent(readings.pickaxe() * PICKAXE_WEIGHT
            + readings.weapon() * WEAPON_WEIGHT + readings.armor() * ARMOR_WEIGHT, 100));
        scores.put(Need.SPACE, readings.excessSlots() == 0
            ? 100 : percent(readings.freeSlots(), readings.totalSlots()));
        return new NeedScores(scores);
    }

    public int get(Need need) {
        return scores.get(need);
    }

    /** The lowest bar under the low mark, ignoring needs that are cooling down after a failure. */
    public Optional<Need> mostUrgent(int low, Set<Need> excluded) {
        Need urgent = null;
        for (Need need : Need.values()) {
            if (excluded.contains(need) || get(need) >= low) continue;
            if (urgent == null || get(need) < get(urgent)) urgent = need;
        }
        return Optional.ofNullable(urgent);
    }

    /**
     * A survival need that should interrupt work on another one: health or shelter, below the low
     * mark, and worse than the bar being worked on. Other needs wait, so goals do not alternate.
     */
    public Optional<Need> preempting(Need current, int low, Set<Need> excluded) {
        return mostUrgent(low, excluded)
            .filter(need -> need == Need.HEALTH || need == Need.SHELTER)
            .filter(need -> get(need) < get(current)
                || get(need) == get(current) && need.compareTo(current) < 0);
    }

    public String summary() {
        return scores.entrySet().stream()
            .map(entry -> entry.getKey().name().toLowerCase(Locale.ROOT) + " " + entry.getValue())
            .collect(Collectors.joining(", "));
    }

    private static int percent(double value, double full) {
        if (full <= 0) return 0;
        return (int) Math.round(Math.max(0.0, Math.min(1.0, value / full)) * 100);
    }
}
