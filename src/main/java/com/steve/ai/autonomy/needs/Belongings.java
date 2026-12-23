package com.steve.ai.autonomy.needs;

import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

/** Decides which carried items are working stock and which can go into a chest. */
public final class Belongings {
    private static final Map<String, Integer> RESERVES = Map.ofEntries(
        Map.entry("minecraft:cobblestone", 32),
        Map.entry("minecraft:dirt", 16),
        Map.entry("minecraft:stick", 16),
        Map.entry("minecraft:torch", 64),
        Map.entry("minecraft:coal", 32),
        Map.entry("minecraft:charcoal", 32),
        Map.entry("minecraft:crafting_table", 1),
        Map.entry("minecraft:furnace", 1),
        Map.entry("minecraft:chest", 1),
        Map.entry("minecraft:raw_iron", 24),
        Map.entry("minecraft:iron_ingot", 24),
        Map.entry("minecraft:diamond", 24));
    private static final int WOOD_RESERVE = 32;

    private Belongings() {
    }

    /**
     * @param keep ids that are never put away, such as tools, armor and food
     * @return the amount of each item above its reserve, in a stable order
     */
    public static Map<String, Integer> excess(Map<String, Integer> carried, Set<String> keep) {
        Map<String, Integer> excess = new TreeMap<>();
        carried.forEach((id, count) -> {
            if (keep.contains(id)) return;
            int surplus = count - reserveOf(id);
            if (surplus > 0) excess.put(id, surplus);
        });
        return excess;
    }

    private static int reserveOf(String id) {
        if (id.endsWith("_log") || id.endsWith("_planks")) return WOOD_RESERVE;
        return RESERVES.getOrDefault(id, 0);
    }
}
