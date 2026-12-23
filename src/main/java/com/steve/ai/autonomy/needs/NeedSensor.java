package com.steve.ai.autonomy.needs;

import com.steve.ai.action.Task;
import com.steve.ai.action.actions.Approach;
import com.steve.ai.action.actions.Digging;
import com.steve.ai.autonomy.ladder.ItemPlanner;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.perception.BlockSearch;
import com.steve.ai.security.PermissionManager;
import com.steve.ai.security.WildResources;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.component.DataComponents;
import net.minecraft.core.registries.BuiltInRegistries;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.ItemTags;
import net.minecraft.tags.TagKey;
import net.minecraft.world.Container;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.entity.EquipmentSlot;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Item;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.pathfinder.Path;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/** Reads the facts behind the bars and the plans from the server world. Server thread only. */
public final class NeedSensor {
    private static final double PICKUP_RANGE = 8;
    private static final double HUNT_RANGE = 32;
    private static final int FURNACE_RANGE = 4;
    private static final int EXPLORE_DISTANCE = 24;
    private static final int DRY_LAND_RANGE = 24;
    private static final int DRY_LAND_TRIES = 12;
    private static final int MIN_WALK = 8;
    private static final int NEAR_HOME = 16;
    private static final int SOURCE_RADIUS = 12;
    private static final int VEIN = 2;
    private static final double[] HOP_TURNS = {0, Math.PI / 4, -Math.PI / 4, Math.PI / 2, -Math.PI / 2};
    /** Upper bound for one look around; the nearest match normally ends the search much earlier. */
    private static final int LOOK_BUDGET = 32 * 4_096;
    private static final Set<Item> UNSAFE_FOOD = Set.of(Items.ROTTEN_FLESH, Items.SPIDER_EYE,
        Items.POISONOUS_POTATO, Items.PUFFERFISH, Items.SUSPICIOUS_STEW, Items.CHORUS_FRUIT);
    private static final Set<Item> PRECIOUS_FOOD = Set.of(Items.GOLDEN_APPLE, Items.ENCHANTED_GOLDEN_APPLE);

    private NeedSensor() {
    }

    // ── Bars ────────────────────────────────────────────────────────

    public static NeedReadings read(SteveEntity steve) {
        List<ItemStack> contents = steve.getSteveInventory().getContents();
        int slots = steve.getSteveInventory().getSlotCount();
        int nutrition = contents.stream().filter(NeedSensor::isMeal)
            .mapToInt(stack -> stack.get(DataComponents.FOOD).nutrition() * stack.getCount()).sum();
        Set<String> excess = excess(contents).keySet();
        int excessSlots = (int) contents.stream().filter(stack -> excess.contains(idOf(stack))).count();
        return new NeedReadings(steve.getHealth(), steve.getMaxHealth(), nutrition,
            isNight(steve), isCovered(steve),
            bestCondition(steve, List.of(ItemTags.PICKAXES)),
            bestCondition(steve, List.of(ItemTags.SWORDS, ItemTags.AXES)),
            armorShare(steve), slots - contents.size(), slots, excessSlots);
    }

    public static boolean isNight(SteveEntity steve) {
        return steve.level().isDarkOutside();
    }

    /** Leaves do not count as a roof. */
    public static boolean isCovered(SteveEntity steve) {
        BlockPos head = steve.feetPosition().above();
        return steve.level().getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, head.getX(), head.getZ())
            > head.getY();
    }

    /** Remaining durability of the best item in any of the tags, from 0 to 1. */
    private static double bestCondition(SteveEntity steve, List<TagKey<Item>> kinds) {
        List<ItemStack> candidates = new ArrayList<>(steve.getSteveInventory().getContents());
        candidates.add(steve.getMainHandItem());
        return candidates.stream()
            .filter(stack -> kinds.stream().anyMatch(stack::is))
            .mapToDouble(stack -> stack.getMaxDamage() <= 0
                ? 1.0 : 1.0 - (double) stack.getDamageValue() / stack.getMaxDamage())
            .max().orElse(0.0);
    }

    private static double armorShare(SteveEntity steve) {
        List<EquipmentSlot> slots = List.of(EquipmentSlot.HEAD, EquipmentSlot.CHEST,
            EquipmentSlot.LEGS, EquipmentSlot.FEET);
        return slots.stream().filter(slot -> !steve.getItemBySlot(slot).isEmpty()).count()
            / (double) slots.size();
    }

    // ── Inventory ───────────────────────────────────────────────────

    /** Food worth carrying: safe to eat, golden apples included. */
    private static boolean isMeal(ItemStack stack) {
        return stack.has(DataComponents.FOOD) && !UNSAFE_FOOD.contains(stack.getItem());
    }

    /** Most filling carried meal, or null. Golden apples are left for the player to use. */
    public static Item bestMeal(SteveEntity steve) {
        return steve.getSteveInventory().getContents().stream()
            .filter(stack -> isMeal(stack) && !PRECIOUS_FOOD.contains(stack.getItem()))
            .max(Comparator.comparingInt(stack -> stack.get(DataComponents.FOOD).nutrition()))
            .map(ItemStack::getItem).orElse(null);
    }

    private static Map<String, Integer> carried(List<ItemStack> contents) {
        Map<String, Integer> carried = new HashMap<>();
        contents.forEach(stack -> carried.merge(idOf(stack), stack.getCount(), Integer::sum));
        return carried;
    }

    private static Map<String, Integer> excess(List<ItemStack> contents) {
        Set<String> keep = new HashSet<>();
        for (ItemStack stack : contents) {
            // Anything customized, wearable or that wears out is somebody's belonging, not bulk.
            if (isMeal(stack) || stack.isDamageableItem() || stack.has(DataComponents.EQUIPPABLE)
                    || stack.has(DataComponents.CUSTOM_NAME) || stack.isEnchanted()) keep.add(idOf(stack));
        }
        return Belongings.excess(carried(contents), keep);
    }

    private static String idOf(ItemStack stack) {
        return BuiltInRegistries.ITEM.getKey(stack.getItem()).toString();
    }

    // ── Surroundings ────────────────────────────────────────────────

    /**
     * Looks for what the given need can use. Fields that do not matter for it stay empty.
     *
     * @param heading direction to explore, 0 to 7, or a negative number to stay
     */
    public static NeedWorld look(SteveEntity steve, Need need, int heading) {
        return look(steve, need, heading, true);
    }

    /** @param mayTravel false when the ways home were tried in vain, so that Steve makes do right here */
    public static NeedWorld look(SteveEntity steve, Need need, int heading, boolean mayTravel) {
        ServerLevel level = (ServerLevel) steve.level();
        BlockPos here = steve.feetPosition();
        List<ItemStack> contents = steve.getSteveInventory().getContents();
        NeedReadings readings = read(steve);
        NeedWorld.Builder world = NeedWorld.builder(here)
            .carried(carried(contents))
            .pickaxe(readings.pickaxe())
            .weapon(readings.weapon())
            .underground(isUnderground(steve))
            .exploreTarget(exploreTarget(steve, level, heading));

        switch (need) {
            case HEALTH, FOOD -> {
                Item meal = bestMeal(steve);
                if (meal != null) world.bestFood(BuiltInRegistries.ITEM.getKey(meal).toString());
                lookForFood(steve, level, world);
            }
            case SHELTER -> world.missingWalls(Shelter.missingWalls(level, here).size())
                .hop(Shelter.isDry(level, here) ? null : dryLand(steve, level, heading))
                .nearestFill(nearest(steve, level, state -> state.is(Blocks.DIRT)
                    || state.is(Blocks.GRASS_BLOCK) || readings.pickaxe() > 0 && state.is(Blocks.STONE)));
            case KIT -> world.nearestLog(nearestLog(steve, level));
            case SPACE -> {
                BlockPos chest = usableChest(steve, level, readings.excessSlots());
                BlockPos home = steve.getMemory().getNeeds().getHome();
                BlockPos destination = chest != null ? chest : home;
                world.excess(excess(contents)).chest(chest).chestSpot(chestSpot(level, here))
                    .nearestLog(nearestLog(steve, level));
                if (mayTravel && destination != null && !here.closerThan(destination, NEAR_HOME)) {
                    world.hop(hopTowards(steve, destination, 0));
                } else if (!mayTravel && chest != null && !here.closerThan(chest, NEAR_HOME)) {
                    world.chest(null);
                }
            }
        }
        return world.build();
    }

    /**
     * Looks for what the next steps of the ladder can use.
     *
     * @param mayDig false when digging failed here a moment ago
     */
    public static NeedWorld lookForMining(SteveEntity steve, int heading, boolean mayDig) {
        ServerLevel level = (ServerLevel) steve.level();
        BlockPos here = steve.feetPosition();
        NeedWorld.Builder world = NeedWorld.builder(here)
            .carried(owned(steve))
            .underground(isUnderground(steve))
            .canDig(mayDig && Digging.canStart(steve))
            .furnaceNearby(isFurnaceNearby(level, here))
            .nearestLog(nearestLog(steve, level))
            .exploreTarget(exploreTarget(steve, level, heading));
        for (String source : ItemPlanner.sources()) {
            BlockPos found = nearestPosition(steve, level, state -> {
                String path = BuiltInRegistries.BLOCK.getKey(state.getBlock()).getPath();
                return path.equals(source) || path.equals("deepslate_" + source);
            }, SOURCE_RADIUS);
            if (found == null) continue;
            Block block = level.getBlockState(found).getBlock();
            int count = (int) BlockPos.betweenClosedStream(found.offset(-VEIN, -VEIN, -VEIN),
                found.offset(VEIN, VEIN, VEIN)).filter(position -> level.getBlockState(position).is(block)
                    && mayTake(steve, level, position)).count();
            world.source(BuiltInRegistries.BLOCK.getKey(block).toString(), Math.max(1, count));
        }
        return world.build();
    }

    /** Everything Steve has on him, including what he holds and wears. */
    public static Map<String, Integer> owned(SteveEntity steve) {
        List<ItemStack> all = new ArrayList<>(steve.getSteveInventory().getContents());
        for (EquipmentSlot slot : EquipmentSlot.values()) {
            if (!steve.getItemBySlot(slot).isEmpty()) all.add(steve.getItemBySlot(slot));
        }
        return carried(all);
    }

    /** Pickup of one kind of item that lies where Steve died, or an empty list. */
    public static List<Task> lostItemNear(SteveEntity steve, BlockPos spot) {
        return steve.level().getEntitiesOfClass(ItemEntity.class, steve.getBoundingBox().inflate(PICKUP_RANGE),
                item -> item.isAlive() && item.blockPosition().closerThan(spot, 2 * PICKUP_RANGE)
                    && steve.getSteveInventory().canInsert(item.getItem())).stream()
            .min(Comparator.comparingDouble(steve::distanceToSqr))
            .map(item -> List.of(WorkSteps.quantified("pickup_item", "item", idOf(item.getItem()),
                item.getItem().getCount()))).orElse(List.of());
    }

    /** Deep below a roof of rock, or somewhere without a way out on foot: either way Steve has to dig. */
    public static boolean isUnderground(SteveEntity steve) {
        BlockPos here = steve.feetPosition();
        ServerLevel level = (ServerLevel) steve.level();
        return OpenGround.isDeep(level, here)
            || steve.getMemory().getNeeds().getStuckSense().isStuck(here)
            || !OpenGround.isReachable(level, here, steve.onGround());
    }

    private static boolean isFurnaceNearby(ServerLevel level, BlockPos here) {
        for (BlockPos position : BlockPos.betweenClosed(
                here.offset(-FURNACE_RANGE, -1, -FURNACE_RANGE), here.offset(FURNACE_RANGE, 1, FURNACE_RANGE))) {
            if (level.isLoaded(position) && position.closerThan(here, FURNACE_RANGE)
                    && level.getBlockState(position).is(Blocks.FURNACE)) return true;
        }
        return false;
    }

    /** Trees grow above; from a mine the surface comes first. */
    private static String nearestLog(SteveEntity steve, ServerLevel level) {
        return isUnderground(steve) ? null : nearest(steve, level, state -> state.is(BlockTags.LOGS));
    }

    private static void lookForFood(SteveEntity steve, ServerLevel level, NeedWorld.Builder world) {
        level.getEntitiesOfClass(ItemEntity.class, steve.getBoundingBox().inflate(PICKUP_RANGE),
                item -> item.isAlive() && isMeal(item.getItem())
                    && steve.getSteveInventory().canInsert(item.getItem())).stream()
            .min(Comparator.comparingDouble(steve::distanceToSqr))
            .ifPresent(item -> world.foodDrop(idOf(item.getItem()), item.getItem().getCount()));
        // Animals graze above; from a mine the surface comes first.
        if (!isUnderground(steve)) level.getEntitiesOfClass(Animal.class, steve.getBoundingBox().inflate(HUNT_RANGE),
                animal -> mayHunt(steve, level, animal)).stream()
            .min(Comparator.comparingDouble(steve::distanceToSqr))
            .ifPresent(animal -> world.huntable(
                BuiltInRegistries.ENTITY_TYPE.getKey(animal.getType()).getPath()));
        world.furnaceNearby(isFurnaceNearby(level, steve.blockPosition()));
    }

    /** Registry id of the nearest block Steve may take on his own initiative, or null. */
    private static String nearest(SteveEntity steve, ServerLevel level, Predicate<BlockState> matches) {
        BlockPos found = nearestPosition(steve, level, matches, SteveConfig.AUTONOMY_SEARCH_RADIUS.get());
        return found == null ? null
            : BuiltInRegistries.BLOCK.getKey(level.getBlockState(found).getBlock()).toString();
    }

    private static BlockPos nearestPosition(SteveEntity steve, ServerLevel level, Predicate<BlockState> matches,
            int radius) {
        BlockSearch search = new BlockSearch(level, steve.blockPosition(), radius, matches,
            position -> mayTake(steve, level, position)
                && !steve.getMemory().getNeeds().isUnreachable(position)
                && Approach.isWithinReach(level, position));
        search.advance(LOOK_BUDGET);
        return search.nearest();
    }

    /** Natural, unprotected, close enough to home and not what keeps Steve from falling. */
    public static boolean mayTake(SteveEntity steve, ServerLevel level, BlockPos position) {
        return isInTerritory(steve, level, position)
            && !PermissionManager.getInstance().isProtected(level, position)
            && WildResources.isWild(level, position, steve.getMemory().getNeeds().getPlacedChests())
            && !isFootingOverDrop(steve, level, position);
    }

    private static boolean isFootingOverDrop(SteveEntity steve, ServerLevel level, BlockPos position) {
        return position.equals(steve.feetPosition().below())
            && level.getBlockState(position.below()).getCollisionShape(level, position.below()).isEmpty();
    }

    /** Wild food animals near home. One that is frozen in a chunk that does not tick cannot be killed. */
    public static boolean mayHunt(SteveEntity steve, ServerLevel level, Entity entity) {
        return level.isPositionEntityTicking(entity.blockPosition()) && isInTerritory(steve, level, entity.blockPosition())
            && !PermissionManager.getInstance().isProtected(level, entity.blockPosition())
            && WildResources.isGame(level, entity);
    }

    private static boolean isInTerritory(SteveEntity steve, ServerLevel level, BlockPos position) {
        return steve.getMemory().getNeeds().isNearHome(position,
            level.dimension().identifier().toString(), SteveConfig.AUTONOMY_RADIUS.get());
    }

    /** Steve's own chest, unless it is gone or too full. What he cannot see from here he believes to be fine. */
    private static BlockPos usableChest(SteveEntity steve, ServerLevel level, int stacks) {
        BlockPos chest = steve.getMemory().getNeeds().getChest();
        if (chest == null || !level.isLoaded(chest)) return chest;
        if (!(level.getBlockEntity(chest) instanceof Container container)) return null;
        int empty = 0;
        for (int slot = 0; slot < container.getContainerSize(); slot++) {
            if (container.getItem(slot).isEmpty()) empty++;
        }
        return empty >= Math.min(stacks, container.getContainerSize() / 2) ? chest : null;
    }

    private static BlockPos chestSpot(ServerLevel level, BlockPos here) {
        for (Direction direction : Direction.Plane.HORIZONTAL) {
            BlockPos spot = here.relative(direction);
            if (level.isLoaded(spot) && level.getBlockState(spot).isAir()
                    && level.getBlockState(spot.above()).isAir()
                    && level.getBlockState(spot.below()).isFaceSturdy(level, spot.below(), Direction.UP)
                    && !PermissionManager.getInstance().isProtected(level, spot)) return spot;
        }
        return null;
    }

    /** The nearest place on the surface where a shelter would stay dry, or else somewhere further on. */
    private static BlockPos dryLand(SteveEntity steve, ServerLevel level, int heading) {
        BlockPos here = steve.feetPosition();
        int tries = 0;
        for (int ring = 1; ring <= DRY_LAND_RANGE && tries < DRY_LAND_TRIES; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z++) {
                    BlockPos column = here.offset(x, 0, z);
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring || !level.isLoaded(column)) continue;
                    BlockPos ground = groundAt(level, column);
                    if (!isStandable(level, ground) || !Shelter.isDry(level, ground)) continue;
                    Path path = steve.getNavigation().createPath(ground, 0);
                    // No answer at all only means that he is in the air for a moment.
                    if (path == null || path.canReach()) return ground;
                    if (++tries >= DRY_LAND_TRIES) return exploreTarget(steve, level, heading);
                }
            }
        }
        return exploreTarget(steve, level, heading);
    }

    private static BlockPos exploreTarget(SteveEntity steve, ServerLevel level, int heading) {
        if (heading < 0) return null;
        // Try the wanted heading first, then the others in turn.
        for (int turn = 0; turn < 8; turn++) {
            BlockPos column = columnAt(steve, heading + turn);
            if (!level.isLoaded(column) || !isInTerritory(steve, level, column)) continue;
            BlockPos place = walkableTowards(steve, level, column);
            if (place != null && !steve.getMemory().getNeeds().isDeadEnd(place)) return place;
        }
        return null;
    }

    /** True when there is land around him but no path to any of it that is not a dead end, or when he swims and sees none. */
    public static boolean isCutOff(SteveEntity steve) {
        ServerLevel level = (ServerLevel) steve.level();
        boolean land = false;
        for (int turn = 0; turn < 8; turn++) {
            BlockPos column = columnAt(steve, turn);
            if (!level.isLoaded(column) || !isStandable(level, groundAt(level, column))) continue;
            land = true;
            BlockPos place = walkableTowards(steve, level, column);
            if (place != null && !steve.getMemory().getNeeds().isDeadEnd(place)) return false;
        }
        return land || steve.isInWater();
    }

    /** One of eight places around Steve, at the distance he explores. */
    private static BlockPos columnAt(SteveEntity steve, int turn) {
        double angle = Math.PI / 4 * (turn % 8);
        return steve.blockPosition().offset((int) Math.round(Math.cos(angle) * EXPLORE_DISTANCE), 0,
            (int) Math.round(Math.sin(angle) * EXPLORE_DISTANCE));
    }

    /** The next place to walk to on a longer way, or null. Later attempts turn further away from the direct line. */
    public static BlockPos hopTowards(SteveEntity steve, BlockPos destination, int attempt) {
        ServerLevel level = (ServerLevel) steve.level();
        BlockPos here = steve.blockPosition();
        double x = destination.getX() - here.getX();
        double z = destination.getZ() - here.getZ();
        double distance = Math.sqrt(x * x + z * z);
        if (distance <= EXPLORE_DISTANCE) return destination;
        for (int turn = attempt; turn < attempt + HOP_TURNS.length; turn++) {
            double angle = Math.atan2(z, x) + HOP_TURNS[turn % HOP_TURNS.length];
            BlockPos column = here.offset((int) Math.round(Math.cos(angle) * EXPLORE_DISTANCE), 0,
                (int) Math.round(Math.sin(angle) * EXPLORE_DISTANCE));
            if (!level.isLoaded(column)) continue;
            BlockPos place = walkableTowards(steve, level, column);
            if (place != null && !steve.getMemory().getNeeds().isDeadEnd(place)) return place;
        }
        return null;
    }

    /** The ground in this column, or as far as Steve gets on the way there; null when that is not worth it. */
    private static BlockPos walkableTowards(SteveEntity steve, ServerLevel level, BlockPos column) {
        BlockPos ground = groundAt(level, column);
        if (!isStandable(level, ground)) return null;
        Path path = steve.getNavigation().createPath(ground, 1);
        if (path == null || path.getEndNode() == null) return null;
        if (path.canReach()) return ground;
        BlockPos end = path.getEndNode().asBlockPos();
        return end.closerThan(steve.blockPosition(), MIN_WALK) ? null : end;
    }

    /** Where somebody stands in this column under the open sky; treetops do not count as ground. */
    public static BlockPos groundAt(ServerLevel level, BlockPos column) {
        BlockPos.MutableBlockPos ground = level.getHeightmapPos(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, column)
            .mutable();
        while (ground.getY() > level.getMinY() + 1) {
            BlockState below = level.getBlockState(ground.below());
            boolean isPlant = below.is(BlockTags.LOGS) || below.is(BlockTags.LEAVES);
            if (!isPlant && below.getFluidState().isEmpty() && !below.getCollisionShape(level, ground.below()).isEmpty()
                    || !below.getFluidState().isEmpty()) break;
            ground.move(Direction.DOWN);
        }
        return ground.immutable();
    }

    /** Solid ground with room for a Steve and no water or lava around his feet. */
    public static boolean isStandable(ServerLevel level, BlockPos feet) {
        return level.isLoaded(feet) && level.getBlockState(feet.below()).isFaceSturdy(level, feet.below(), Direction.UP)
            && level.getBlockState(feet).getCollisionShape(level, feet).isEmpty()
            && level.getBlockState(feet.above()).getCollisionShape(level, feet.above()).isEmpty()
            && level.getFluidState(feet).isEmpty() && level.getFluidState(feet.above()).isEmpty()
            && level.getFluidState(feet.below()).isEmpty();
    }
}
