package com.steve.ai.gametest;

import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.life.LifeKeeper;
import com.steve.ai.autonomy.life.LifeRecord;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.perception.BlockSearch;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BiomeTags;
import net.minecraft.tags.BlockTags;
import net.minecraft.util.RandomSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.gamerules.GameRules;
import net.minecraft.world.level.levelgen.FlatLevelSource;
import net.minecraft.world.phys.Vec3;

/**
 * Ten game days in a natural world without a single command. There are animals but no monsters, because
 * Minecraft only spawns those near players. It takes minutes and needs the world of
 * {@code src/naturalworld}, so it only runs through {@code scripts/survival_proof.sh}.
 */
@SteveGameTestNamespace("steve_proof")
public final class SurvivalProofGameTests {
    /** Picks the place in the world; the same seed starts in the same area. */
    private static final String SEED_PROPERTY = "steve.proofSeed";
    private static final int RANGE = 1_000_000;
    private static final int DAY = 24_000;
    private static final int DAYS = 10;
    private static final int MAX_LLM_CALLS_PER_DAY = 24;
    private static final int MAX_DEATHS = 3;

    private SurvivalProofGameTests() {
    }

    @SteveGameTest(structure = "steve:empty", padding = 16, maxTicks = DAYS * DAY + 1_000)
    public static void steveLivesTenDaysOnHisOwn(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        helper.assertTrue(!(level.getChunkSource().getGenerator() instanceof FlatLevelSource),
            "This test needs a natural world; use scripts/survival_proof.sh");
        // NeoForge's test server turns this off, which would leave the world without animals.
        level.getGameRules().set(GameRules.SPAWN_MOBS, true, level.getServer());
        NightGameTests.setTime(helper, "0");
        long seed = Long.getLong(SEED_PROPERTY, 1L);
        RandomSource random = RandomSource.createThreadLocalInstance(seed);
        BlockPos start = findStart(level, new BlockPos(
            random.nextIntBetweenInclusive(-RANGE, RANGE), 0, random.nextIntBetweenInclusive(-RANGE, RANGE)));
        // Only until Steve keeps his own surroundings awake.
        ChunkPos chunk = ChunkPos.containing(start);
        level.setChunkForced(chunk.x(), chunk.z(), true);
        helper.runAfterDelay(200, () -> level.setChunkForced(chunk.x(), chunk.z(), false));
        SteveEntity first = new SteveEntity(SteveMod.STEVE_ENTITY.get(), level);
        first.setSteveName("Proof");
        first.setPos(Vec3.atBottomCenterOf(start));
        level.addFreshEntity(first);
        first.getAutonomyController().setMode(AutonomyMode.PROACTIVE);
        SteveMod.LOGGER.info("PROOF seed {} starts at {} in {}", seed, start.toShortString(),
            level.getBiome(start).getRegisteredName());

        for (int day = 1; day <= DAYS; day++) {
            int today = day;
            helper.runAfterDelay((long) day * DAY, () -> {
                LifeRecord life = lifeOf(level, first);
                SteveMod.LOGGER.info("PROOF day {}: {} {}", today, life == null ? "gone" : life.summary(),
                    life == null ? "" : life.getAdvancements());
                helper.assertTrue(life != null, "Steve must be alive or on his way back");
                SteveEntity current = SteveMod.getSteveManager().getSteve(first.getUUID());
                if (current != null) {
                    SteveMod.LOGGER.info("PROOF at {}: {}", current.blockPosition().toShortString(),
                        current.getAutonomyController().getStatusSummary());
                }
                if (today < DAYS) return;
                helper.assertTrue(life.getAdvancements().contains("minecraft:story/iron_tools"),
                    "Steve must have made an iron pickaxe");
                helper.assertTrue(life.getDeaths() <= MAX_DEATHS, "At most 3 deaths, not " + life.getDeaths());
                helper.assertTrue(life.getLlmCalls() <= DAYS * MAX_LLM_CALLS_PER_DAY,
                    "Too many LLM calls: " + life.getLlmCalls());
                helper.succeed();
            });
        }
    }

    private static LifeRecord lifeOf(ServerLevel level, SteveEntity first) {
        SteveEntity current = SteveMod.getSteveManager().getSteve(first.getUUID());
        return current != null ? current.getMemory().getLife()
            : LifeKeeper.of(level.getServer()).findDead(first.getSteveName());
    }

    /** Like a player, Steve starts on dry land with a tree in sight, not in the middle of an ocean. */
    private static BlockPos findStart(ServerLevel level, BlockPos center) {
        for (int ring = 0; ring < 64; ring++) {
            for (int x = -ring; x <= ring; x++) {
                for (int z = -ring; z <= ring; z++) {
                    if (Math.max(Math.abs(x), Math.abs(z)) != ring) continue;
                    BlockPos column = center.offset(x * 96, 0, z * 96);
                    // Biomes cost almost nothing to look up, chunks do.
                    var biome = level.getUncachedNoiseBiome(column.getX() >> 2, 16, column.getZ() >> 2);
                    if (!biome.is(BiomeTags.IS_FOREST)
                            && !biome.is(Biomes.PLAINS)) continue;
                    for (int dx = -32; dx <= 32; dx += 16) {
                        for (int dz = -32; dz <= 32; dz += 16) level.getChunk(column.offset(dx, 0, dz));
                    }
                    BlockPos ground = NeedSensor.groundAt(level, column);
                    BlockSearch trees = new BlockSearch(level, ground, 24, state -> state.is(BlockTags.LOGS), log -> true);
                    trees.advance(Integer.MAX_VALUE);
                    if (NeedSensor.isStandable(level, ground) && trees.nearest() != null) return ground;
                }
            }
        }
        throw new IllegalStateException("No land with trees near " + center.toShortString());
    }
}
