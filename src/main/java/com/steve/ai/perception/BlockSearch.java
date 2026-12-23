package com.steve.ai.perception;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.core.SectionPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.LevelChunkSection;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.function.Predicate;

/**
 * Finds the nearest matching block in loaded chunks, spread over as many ticks as the caller wants.
 *
 * <p>Chunk sections are visited nearest first and skipped when their palette rules the block out, so
 * most of the volume costs nothing. Only blocks with an open side are reported: Steve looks for what
 * can be seen and reached, not for ore sealed inside rock.</p>
 */
public final class BlockSearch {
    private static final int SECTION_SIZE = 16;
    private static final int SECTION_BLOCKS = SECTION_SIZE * SECTION_SIZE * SECTION_SIZE;

    private final ServerLevel level;
    private final BlockPos origin;
    private final double maxDistanceSquared;
    private final Predicate<BlockState> matches;
    private final Predicate<BlockPos> accepts;
    private final List<Section> sections = new ArrayList<>();

    private int sectionIndex;
    private BlockPos nearest;
    private double nearestDistance = Double.POSITIVE_INFINITY;

    /**
     * @param matches cheap check on the block itself
     * @param accepts further checks on a position that would be the new nearest
     */
    public BlockSearch(ServerLevel level, BlockPos origin, int radius,
            Predicate<BlockState> matches, Predicate<BlockPos> accepts) {
        this.level = level;
        this.origin = origin.immutable();
        this.maxDistanceSquared = (double) radius * radius;
        this.matches = matches;
        this.accepts = accepts;
        collectSections(radius);
    }

    /**
     * Looks at whole sections until about {@code blockBudget} blocks were read.
     *
     * @return true when the search is over
     */
    public boolean advance(int blockBudget) {
        int remaining = blockBudget;
        while (sectionIndex < sections.size() && remaining > 0) {
            Section section = sections.get(sectionIndex);
            if (section.distance >= nearestDistance) {
                sectionIndex = sections.size();
                break;
            }
            sectionIndex++;
            if (scan(section)) remaining -= SECTION_BLOCKS;
        }
        return sectionIndex >= sections.size();
    }

    /** The nearest accepted block so far, or null. */
    public BlockPos nearest() {
        return nearest;
    }

    private void collectSections(int radius) {
        int minY = Math.max(level.getMinSectionY(), SectionPos.blockToSectionCoord(origin.getY() - radius));
        int maxY = Math.min(level.getMaxSectionY(), SectionPos.blockToSectionCoord(origin.getY() + radius));
        for (int x = SectionPos.blockToSectionCoord(origin.getX() - radius);
                x <= SectionPos.blockToSectionCoord(origin.getX() + radius); x++) {
            for (int z = SectionPos.blockToSectionCoord(origin.getZ() - radius);
                    z <= SectionPos.blockToSectionCoord(origin.getZ() + radius); z++) {
                for (int y = minY; y <= maxY; y++) {
                    double distance = square(gap(origin.getX(), x)) + square(gap(origin.getY(), y))
                        + square(gap(origin.getZ(), z));
                    if (distance <= maxDistanceSquared) sections.add(new Section(x, y, z, distance));
                }
            }
        }
        sections.sort(Comparator.comparingDouble(Section::distance));
    }

    /** Returns false when the section could be skipped without reading its blocks. */
    private boolean scan(Section target) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(target.x, target.z);
        if (chunk == null) return false;
        LevelChunkSection section = chunk.getSection(level.getSectionIndexFromSectionY(target.y));
        if (section.hasOnlyAir() || !section.maybeHas(matches)) return false;

        BlockPos.MutableBlockPos position = new BlockPos.MutableBlockPos();
        for (int y = 0; y < SECTION_SIZE; y++) {
            for (int z = 0; z < SECTION_SIZE; z++) {
                for (int x = 0; x < SECTION_SIZE; x++) {
                    if (!matches.test(section.getBlockState(x, y, z))) continue;
                    position.set(SectionPos.sectionToBlockCoord(target.x, x),
                        SectionPos.sectionToBlockCoord(target.y, y),
                        SectionPos.sectionToBlockCoord(target.z, z));
                    double distance = position.distSqr(origin);
                    if (distance > maxDistanceSquared || distance >= nearestDistance
                            || !isExposed(position) || !accepts.test(position)) continue;
                    nearest = position.immutable();
                    nearestDistance = distance;
                }
            }
        }
        return true;
    }

    private boolean isExposed(BlockPos position) {
        for (Direction direction : Direction.values()) {
            BlockPos neighbor = position.relative(direction);
            if (level.isLoaded(neighbor)
                    && !level.getBlockState(neighbor).isCollisionShapeFullBlock(level, neighbor)) return true;
        }
        return false;
    }

    /** Distance along one axis from a block to the closest block of a section. */
    private static int gap(int block, int section) {
        int start = SectionPos.sectionToBlockCoord(section);
        return Math.max(0, Math.max(start - block, block - (start + SECTION_SIZE - 1)));
    }

    private static double square(double value) {
        return value * value;
    }

    private record Section(int x, int y, int z, double distance) {
    }
}
