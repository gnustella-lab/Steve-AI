package com.steve.ai.autonomy.needs;

import net.minecraft.core.BlockPos;
import net.minecraft.nbt.CompoundTag;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Deque;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/** What a self-directed Steve must not forget across restarts. */
public final class NeedsMemory {
    private static final int MAX_SHELTER_BLOCKS = 16;
    private static final int MAX_UNREACHABLE = 32;
    private static final int MAX_PLACED_CHESTS = 64;
    private static final double UNREACHABLE_RANGE = 4;

    private BlockPos home;
    private String homeDimension = "";
    private BlockPos chest;
    private final Set<BlockPos> placedChests = new LinkedHashSet<>();
    private final List<BlockPos> shelter = new ArrayList<>();
    private long llmDay;
    private int llmCallsToday;
    /** Places Steve could not walk to, oldest first. Not saved: the world may change. */
    private final Deque<BlockPos> unreachable = new ArrayDeque<>();
    /** Places Steve walked to and had to dig his way out of, oldest first. Not saved either. */
    private final Deque<BlockPos> deadEnds = new ArrayDeque<>();
    private final StuckSense stuckSense = new StuckSense();

    /** Moving home also forgets the chest, which belonged to the old one. */
    public void setHome(BlockPos position, String dimension) {
        home = position.immutable();
        homeDimension = dimension;
        chest = null;
    }

    public boolean hasHomeIn(String dimension) {
        return home != null && homeDimension.equals(dimension);
    }

    /** Horizontal distance only: caves and hills around home still count as near. */
    public boolean isNearHome(BlockPos position, String dimension, int radius) {
        return hasHomeIn(dimension)
            && Math.abs(position.getX() - home.getX()) <= radius
            && Math.abs(position.getZ() - home.getZ()) <= radius;
    }

    public BlockPos getHome() {
        return home;
    }

    public String getHomeDimension() {
        return homeDimension;
    }

    public void addUnreachable(BlockPos position) {
        unreachable.addLast(position.immutable());
        if (unreachable.size() > MAX_UNREACHABLE) unreachable.removeFirst();
    }

    /** What stands next to a place that could not be reached cannot be reached either. */
    public boolean isUnreachable(BlockPos position) {
        return unreachable.stream().anyMatch(place -> place.closerThan(position, UNREACHABLE_RANGE));
    }

    public void addDeadEnd(BlockPos position) {
        deadEnds.addLast(position.immutable());
        if (deadEnds.size() > MAX_UNREACHABLE) deadEnds.removeFirst();
    }

    public boolean isDeadEnd(BlockPos position) {
        return deadEnds.stream().anyMatch(place -> place.closerThan(position, UNREACHABLE_RANGE));
    }

    public void forgetUnreachable() {
        unreachable.clear();
    }

    public StuckSense getStuckSense() {
        return stuckSense;
    }

    public BlockPos getChest() {
        return chest;
    }

    public void setChest(BlockPos position) {
        chest = position == null ? null : position.immutable();
        if (chest != null) addPlacedChest(chest);
    }

    private void addPlacedChest(BlockPos position) {
        placedChests.add(position);
        if (placedChests.size() > MAX_PLACED_CHESTS) placedChests.remove(placedChests.iterator().next());
    }

    /** Every chest Steve has put down himself, also the full ones he no longer uses. */
    public Set<BlockPos> getPlacedChests() {
        return Set.copyOf(placedChests);
    }

    /** Blocks Steve placed around himself and still has to take down. */
    public List<BlockPos> getShelter() {
        return List.copyOf(shelter);
    }

    public boolean hasShelter() {
        return !shelter.isEmpty();
    }

    public void addShelterBlock(BlockPos position) {
        if (shelter.size() < MAX_SHELTER_BLOCKS) shelter.add(position.immutable());
    }

    public void clearShelter() {
        shelter.clear();
    }

    /** Charges one LLM call to the given game day, or returns false when the day is spent. */
    public boolean tryUseLlmCall(long day, int maximumPerDay) {
        if (day != llmDay) {
            llmDay = day;
            llmCallsToday = 0;
        }
        if (llmCallsToday >= maximumPerDay) return false;
        llmCallsToday++;
        return true;
    }

    public CompoundTag save() {
        CompoundTag tag = new CompoundTag();
        if (home != null) {
            tag.putLong("Home", home.asLong());
            tag.putString("HomeDimension", homeDimension);
        }
        if (chest != null) tag.putLong("Chest", chest.asLong());
        tag.putLongArray("PlacedChests", placedChests.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putLongArray("Shelter", shelter.stream().mapToLong(BlockPos::asLong).toArray());
        tag.putLong("LlmDay", llmDay);
        tag.putInt("LlmCallsToday", llmCallsToday);
        return tag;
    }

    /** Full replacement: anything missing from the tag is forgotten. */
    public void load(CompoundTag tag) {
        home = tag.getLong("Home").map(BlockPos::of).orElse(null);
        homeDimension = tag.getStringOr("HomeDimension", "");
        chest = tag.getLong("Chest").map(BlockPos::of).orElse(null);
        placedChests.clear();
        tag.getLongArray("PlacedChests").ifPresent(chests ->
            Arrays.stream(chests).mapToObj(BlockPos::of).forEach(this::addPlacedChest));
        shelter.clear();
        tag.getLongArray("Shelter").ifPresent(blocks ->
            Arrays.stream(blocks).mapToObj(BlockPos::of).forEach(this::addShelterBlock));
        llmDay = tag.getLongOr("LlmDay", 0L);
        llmCallsToday = Math.max(0, tag.getIntOr("LlmCallsToday", 0));
    }
}
