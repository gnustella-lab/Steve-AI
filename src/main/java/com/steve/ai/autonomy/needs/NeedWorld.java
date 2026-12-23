package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;

import java.util.HashMap;
import java.util.Map;

/**
 * Immutable facts the planner may use. Ids are registry ids; a null field means "not seen nearby".
 *
 * @param pickaxe       remaining durability of the best pickaxe, 0 to 1
 * @param weapon        remaining durability of the best sword or axe, 0 to 1
 * @param bestFood      carried item to eat first
 * @param huntable      entity path of the nearest wild animal, such as {@code cow}
 * @param missingWalls  blocks needed to close a shelter around the current position
 * @param excess        items that can be put away, with amounts
 * @param chest         Steve's own chest, still standing
 * @param chestSpot     free position next to Steve for a new chest
 * @param sources       nearest visible vein of each kind of block, keyed by kind such as {@code iron_ore}
 * @param canDig        a shaft can be started from here
 * @param underground   there is rock above Steve
 * @param hop           next stop on the way to the chest, home or dry land; null when Steve is close enough
 * @param exploreTarget somewhere else to look, already bounded by the server
 */
public record NeedWorld(
    BlockPos position,
    Map<String, Integer> carried,
    double pickaxe,
    double weapon,
    String bestFood,
    String nearestLog,
    String nearestFill,
    String huntable,
    String foodDrop,
    int foodDropCount,
    boolean furnaceNearby,
    int missingWalls,
    Map<String, Integer> excess,
    BlockPos chest,
    BlockPos chestSpot,
    Map<String, Vein> sources,
    boolean canDig,
    boolean underground,
    BlockPos hop,
    BlockPos exploreTarget
) {
    public NeedWorld {
        carried = Map.copyOf(carried);
        excess = Map.copyOf(excess);
    }

    public int count(String id) {
        return carried.getOrDefault(id, 0);
    }

    /** A vein that can be seen: the block to mine and how many of it are close together. */
    public record Vein(String block, int count) {
    }

    public static Builder builder(BlockPos position) {
        return new Builder(position);
    }

    public static final class Builder {
        private final BlockPos position;
        private Map<String, Integer> carried = Map.of();
        private double pickaxe;
        private double weapon;
        private String bestFood;
        private String nearestLog;
        private String nearestFill;
        private String huntable;
        private String foodDrop;
        private int foodDropCount;
        private boolean furnaceNearby;
        private int missingWalls;
        private Map<String, Integer> excess = Map.of();
        private BlockPos chest;
        private BlockPos chestSpot;
        private final Map<String, Vein> sources = new HashMap<>();
        private boolean canDig;
        private boolean underground;
        private BlockPos hop;
        private BlockPos exploreTarget;

        private Builder(BlockPos position) {
            this.position = position;
        }

        public Builder carried(Map<String, Integer> value) { carried = value; return this; }
        public Builder pickaxe(double value) { pickaxe = value; return this; }
        public Builder weapon(double value) { weapon = value; return this; }
        public Builder bestFood(String value) { bestFood = value; return this; }
        public Builder nearestLog(String value) { nearestLog = value; return this; }
        public Builder nearestFill(String value) { nearestFill = value; return this; }
        public Builder huntable(String value) { huntable = value; return this; }
        public Builder foodDrop(String id, int count) { foodDrop = id; foodDropCount = count; return this; }
        public Builder furnaceNearby(boolean value) { furnaceNearby = value; return this; }
        public Builder missingWalls(int value) { missingWalls = value; return this; }
        public Builder excess(Map<String, Integer> value) { excess = value; return this; }
        public Builder chest(BlockPos value) { chest = value; return this; }
        public Builder chestSpot(BlockPos value) { chestSpot = value; return this; }
        /** @param id block id; its form in deep rock counts as the same kind */
        public Builder source(String id, int count) {
            sources.put(id.substring(id.indexOf(':') + 1).replace("deepslate_", ""), new Vein(id, count));
            return this;
        }
        public Builder canDig(boolean value) { canDig = value; return this; }
        public Builder underground(boolean value) { underground = value; return this; }
        public Builder hop(BlockPos value) { hop = value; return this; }
        public Builder exploreTarget(BlockPos value) { exploreTarget = value; return this; }

        public NeedWorld build() {
            return new NeedWorld(position, carried, pickaxe, weapon, bestFood, nearestLog, nearestFill,
                huntable, foodDrop, foodDropCount, furnaceNearby, missingWalls, excess, chest,
                chestSpot, Map.copyOf(sources), canDig, underground, hop, exploreTarget);
        }
    }
}
