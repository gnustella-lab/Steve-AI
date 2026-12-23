package com.steve.ai.autonomy.needs;

import com.steve.ai.action.Task;
import net.minecraft.core.BlockPos;

import java.util.List;
import java.util.Map;

/** Steps that several local planners share: getting wood, crafting tools, moving on. */
public final class WorkSteps {
    private static final int PLANKS_PER_LOG = 4;
    private static final int TABLE_PLANKS = 4;
    private static final int MAX_CRAFT = 64;

    private WorkSteps() {
    }

    public static List<Task> craftTool(NeedWorld world, String tool, int headMaterial, int sticks) {
        boolean stone = world.count("minecraft:cobblestone") >= headMaterial;
        int planks = (stone ? 0 : headMaterial)
            + (world.count("minecraft:stick") >= sticks ? 0 : 2)
            + tablePlanks(world);
        return withPlanks(world, planks,
            quantified("craft", "item", "minecraft:" + (stone ? "stone_" : "wooden_") + tool, 1));
    }

    public static int tablePlanks(NeedWorld world) {
        return world.count("minecraft:crafting_table") > 0 ? 0 : TABLE_PLANKS;
    }

    /** Runs the task once enough planks are carried; until then it works on getting them. */
    public static List<Task> withPlanks(NeedWorld world, int planks, Task task) {
        int missing = planks - planks(world);
        if (missing <= 0) return List.of(task);

        String log = mostCarriedLog(world);
        if (log != null) {
            int batches = Math.min(world.count(log), logsFor(missing));
            // The recipe book only knows the way from logs to planks of the same wood.
            return List.of(quantified("craft", "item", log.replace("_log", "_planks"),
                Math.min(batches * PLANKS_PER_LOG, MAX_CRAFT)));
        }
        if (world.nearestLog() != null) {
            return List.of(
                new Task("search_resource", Map.of("resource", world.nearestLog())),
                quantified("gather", "resource", world.nearestLog(), logsFor(missing)));
        }
        return explore(world);
    }

    private static int logsFor(int planks) {
        return (planks + PLANKS_PER_LOG - 1) / PLANKS_PER_LOG;
    }

    public static int planks(NeedWorld world) {
        return world.carried().entrySet().stream()
            .filter(entry -> entry.getKey().endsWith("_planks"))
            .mapToInt(Map.Entry::getValue).sum();
    }

    public static boolean hasCoal(NeedWorld world) {
        return world.count("minecraft:coal") > 0 || world.count("minecraft:charcoal") > 0;
    }

    private static String mostCarriedLog(NeedWorld world) {
        return world.carried().entrySet().stream()
            .filter(entry -> entry.getKey().endsWith("_log") && !entry.getKey().contains("stripped"))
            .max(Map.Entry.<String, Integer>comparingByValue().thenComparing(Map.Entry.comparingByKey()))
            .map(Map.Entry::getKey).orElse(null);
    }

    /** Looks somewhere else. What Steve misses underground is on the surface. */
    public static List<Task> explore(NeedWorld world) {
        if (world.underground()) return List.of(new Task("surface", Map.of()));
        return world.exploreTarget() == null ? List.of() : List.of(walkTo(world.exploreTarget()));
    }

    public static Task walkTo(BlockPos target) {
        return new Task("pathfind", Map.of("x", target.getX(), "y", target.getY(), "z", target.getZ()));
    }

    public static Task quantified(String action, String key, String id, int quantity) {
        return new Task(action, Map.of(key, id, "quantity", quantity));
    }
}
