package com.steve.ai.autonomy.ladder;

import net.minecraft.advancements.AdvancementHolder;
import net.minecraft.advancements.AdvancementNode;
import net.minecraft.advancements.triggers.Criterion;
import net.minecraft.advancements.triggers.InventoryChangeTrigger;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.MinecraftServer;

import java.util.ArrayList;
import java.util.List;

/** Reads the server's advancements, so that data packs and mods extend what Steve works towards. */
public final class AdvancementLadder {
    private AdvancementLadder() {
    }

    public static List<Rung> read(MinecraftServer server) {
        List<Rung> rungs = new ArrayList<>();
        for (AdvancementNode node : server.getAdvancements().tree().nodes()) {
            int depth = 0;
            for (AdvancementNode parent = node.parent(); parent != null; parent = parent.parent()) depth++;
            AdvancementHolder holder = node.holder();
            // Advancements without a display only unlock recipes.
            if (holder.value().display().isEmpty()) continue;
            rungs.add(new Rung(holder.id().toString(),
                node.parent() == null ? null : node.parent().holder().id().toString(), depth, clauses(holder)));
        }
        return rungs;
    }

    /** Empty unless every requirement can be met by simply having an item. */
    private static List<List<String>> clauses(AdvancementHolder holder) {
        List<List<String>> clauses = new ArrayList<>();
        for (List<String> alternatives : holder.value().requirements().requirements()) {
            List<String> items = new ArrayList<>();
            for (String name : alternatives) items.addAll(itemsOf(holder.value().criteria().get(name)));
            if (items.isEmpty()) return List.of();
            clauses.add(items);
        }
        return clauses;
    }

    private static List<String> itemsOf(Criterion<?> criterion) {
        if (criterion == null
                || !(criterion.triggerInstance() instanceof InventoryChangeTrigger.TriggerInstance having)
                || having.player().isPresent()
                || !having.slots().equals(InventoryChangeTrigger.TriggerInstance.Slots.ANY) || having.items().size() != 1) return List.of();
        var predicate = having.items().get(0);
        // One of it must be enough, and special versions of an item are beyond the planner.
        if (predicate.items().isEmpty() || !predicate.count().matches(1) || !predicate.components().isEmpty()) {
            return List.of();
        }
        return predicate.items().get().stream()
            .map(item -> BuiltInRegistries.ITEM.getKey(item.value()).toString()).toList();
    }
}
