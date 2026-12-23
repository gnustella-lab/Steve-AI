package com.steve.ai.autonomy.life;

import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.AutonomyController;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.needs.NeedSensor;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.execution.AgentState;
import net.minecraft.core.BlockPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.nbt.ListTag;
import net.minecraft.resources.Identifier;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.util.datafix.DataFixTypes;
import net.minecraft.world.damagesource.DamageSource;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.saveddata.SavedDataType;
import net.minecraft.world.phys.Vec3;

import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

/**
 * Keeps self-directed Steves going: their chunks stay loaded, also after a restart, and the dead ones
 * come back home. Only PROACTIVE Steves are listed here.
 */
public final class LifeKeeper extends SavedData {
    private static final int INTERVAL_TICKS = 20;
    /** Not persistent: after a restart the list below asks for the chunks again. */
    private static final TicketType AWAKE = new TicketType(80L,
        TicketType.FLAG_LOADING | TicketType.FLAG_SIMULATION | TicketType.FLAG_KEEP_DIMENSION_ACTIVE);
    /** Checks with loaded entities but without the Steve, before he counts as removed. */
    private static final int MAX_MISSED_CHECKS = 10;
    private static final SavedDataType<LifeKeeper> TYPE = new SavedDataType<>(
        Identifier.fromNamespaceAndPath(SteveMod.MODID, "lives"), LifeKeeper::new,
        CompoundTag.CODEC.xmap(LifeKeeper::load, LifeKeeper::save),
        DataFixTypes.SAVED_DATA_COMMAND_STORAGE);

    private final Map<UUID, Entry> entries = new LinkedHashMap<>();

    private static final class Entry {
        private String dimension;
        private BlockPos position;
        /** What a dead Steve needs to come back as himself; null while he lives. */
        private CompoundTag soul;
        private long returnsAt;
        private int missedChecks;
    }

    public static LifeKeeper of(MinecraftServer server) {
        return server.getDataStorage().computeIfAbsent(TYPE);
    }

    // ── Every second ────────────────────────────────────────────────

    public static void tick(MinecraftServer server) {
        if (server.getTickCount() % INTERVAL_TICKS == 0) of(server).check(server);
    }

    private void check(MinecraftServer server) {
        for (SteveEntity steve : SteveMod.getSteveManager().getActiveSteves()) {
            if (steve.level() instanceof ServerLevel level && level.getServer() == server) note(steve, level);
        }
        int awake = 0;
        Iterator<Map.Entry<UUID, Entry>> iterator = entries.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<UUID, Entry> next = iterator.next();
            Entry entry = next.getValue();
            ServerLevel level = levelOf(server, entry.dimension);
            if (level == null || awake >= SteveConfig.MAX_ANCHORED_STEVES.get()) continue;
            if (entry.soul != null && level.getGameTime() < entry.returnsAt) continue;

            awake++;
            level.getChunkSource().addTicketWithRadius(AWAKE, ChunkPos.containing(entry.position),
                SteveConfig.ANCHOR_RADIUS.get());
            if (entry.soul != null) {
                if (level.isPositionEntityTicking(entry.position) && comeBack(level, next.getKey(), entry)) {
                    entry.soul = null;
                    setDirty();
                }
            } else if (SteveMod.getSteveManager().getSteve(next.getKey()) != null) {
                entry.missedChecks = 0;
            } else if (areEntitiesLoadedAround(level, entry.position)
                    && ++entry.missedChecks > MAX_MISSED_CHECKS) {
                iterator.remove();
                setDirty();
            }
        }
    }

    /** Since the last check he can have walked into the next chunk, which may still be loading. */
    private static boolean areEntitiesLoadedAround(ServerLevel level, BlockPos position) {
        ChunkPos center = ChunkPos.containing(position);
        for (int x = -1; x <= 1; x++) {
            for (int z = -1; z <= 1; z++) {
                if (!level.areEntitiesLoaded(ChunkPos.pack(center.x() + x, center.z() + z))) return false;
            }
        }
        return true;
    }

    private void note(SteveEntity steve, ServerLevel level) {
        if (!steve.isAlive()) return;
        if (!livesOnHisOwn(steve)) {
            if (entries.remove(steve.getUUID()) != null) setDirty();
            return;
        }
        Entry entry = entries.computeIfAbsent(steve.getUUID(), uuid -> new Entry());
        if (entry.soul != null) return;
        entry.dimension = level.dimension().identifier().toString();
        entry.position = steve.blockPosition();
        setDirty();
    }

    private static boolean livesOnHisOwn(SteveEntity steve) {
        AutonomyController controller = steve.getAutonomyController();
        return controller.getMode() == AutonomyMode.PROACTIVE
            && !controller.isStopped() && controller.getState() != AgentState.PAUSED;
    }

    // ── Death and return ────────────────────────────────────────────

    /** Must be called once per death, after Steve dropped everything and before his goals are cleared. */
    public void recordDeath(SteveEntity steve, ServerLevel level) {
        String dimension = level.dimension().identifier().toString();
        LifeRecord life = steve.getMemory().getLife();
        boolean returns = SteveConfig.RESPAWN.get() && livesOnHisOwn(steve);
        long returnsAt = life.recordDeath(steve.blockPosition(), dimension, level.getGameTime(),
            SteveConfig.RESPAWN_DELAY_TICKS.get(), SteveConfig.MAX_DEATHS_PER_DAY.get());
        entries.remove(steve.getUUID());
        setDirty();
        if (!returns) return;

        Entry entry = new Entry();
        BlockPos home = steve.getMemory().getNeeds().getHome();
        boolean hasHome = home != null;
        entry.dimension = hasHome ? steve.getMemory().getNeeds().getHomeDimension() : dimension;
        entry.position = hasHome ? home : steve.blockPosition();
        entry.returnsAt = returnsAt;
        entry.soul = new CompoundTag();
        entry.soul.putString("Name", steve.getSteveName());
        CompoundTag memory = new CompoundTag();
        steve.getAutonomyController().prepareForDeath();
        steve.getMemory().saveToNBT(memory);
        entry.soul.put("Memory", memory);
        entry.soul.put("AccessProfile", steve.getAccessProfile().save());
        entries.put(steve.getUUID(), entry);
        DamageSource cause = steve.getLastDamageSource();
        SteveMod.LOGGER.info("Steve '{}' died at {} ({}) and returns in {} ticks", steve.getSteveName(),
            steve.blockPosition().toShortString(), cause == null ? "unknown" : cause.getMsgId(),
            returnsAt - level.getGameTime());
    }

    private static boolean comeBack(ServerLevel level, UUID uuid, Entry entry) {
        if (SteveMod.getSteveManager().getActiveCount() >= SteveConfig.MAX_ACTIVE_STEVES.get()
                || level.getEntity(uuid) != null) return false;
        BlockPos spot = safeSpot(level, entry.position);
        if (spot == null) return false;
        SteveEntity steve = new SteveEntity(SteveMod.STEVE_ENTITY.get(), level);
        steve.setUUID(uuid);
        steve.setSteveName(entry.soul.getStringOr("Name", "Steve"));
        steve.getMemory().loadFromNBT(entry.soul.getCompoundOrEmpty("Memory"));
        steve.getAccessProfile().load(entry.soul.getCompoundOrEmpty("AccessProfile"));
        steve.setPos(Vec3.atBottomCenterOf(spot));
        if (!level.addFreshEntity(steve)) return false;
        SteveMod.LOGGER.info("Steve '{}' is back at {}", steve.getSteveName(), spot.toShortString());
        return true;
    }

    /** The home position itself or the closest place around it where Steve can stand. */
    private static BlockPos safeSpot(ServerLevel level, BlockPos home) {
        if (NeedSensor.isStandable(level, home)) return home;
        for (int radius = 1; radius <= 8; radius++) {
            for (BlockPos column : BlockPos.betweenClosed(home.offset(-radius, 0, -radius),
                    home.offset(radius, 0, radius))) {
                BlockPos ground = NeedSensor.groundAt(level, column);
                if (NeedSensor.isStandable(level, ground)) return ground;
            }
        }
        return null;
    }

    // ── Queries and commands ────────────────────────────────────────

    /** Forgets a Steve that somebody removed on purpose. */
    public void forget(UUID uuid) {
        if (entries.remove(uuid) != null) setDirty();
    }

    /** Cancels the return of a dead Steve. */
    public boolean forgetDead(String name) {
        boolean removed = entries.values().removeIf(entry -> isDeadSteve(entry, name));
        if (removed) setDirty();
        return removed;
    }

    /** What a dead Steve has been through, or null when nobody of that name is waiting to return. */
    public LifeRecord findDead(String name) {
        return entries.values().stream().filter(entry -> isDeadSteve(entry, name)).findFirst().map(entry -> {
            LifeRecord life = new LifeRecord();
            life.load(entry.soul.getCompoundOrEmpty("Memory").getCompoundOrEmpty("Life"));
            return life;
        }).orElse(null);
    }

    private static boolean isDeadSteve(Entry entry, String name) {
        return entry.soul != null && entry.soul.getStringOr("Name", "").equalsIgnoreCase(name);
    }

    private static ServerLevel levelOf(MinecraftServer server, String dimension) {
        Identifier id = dimension == null ? null : Identifier.tryParse(dimension);
        return id == null ? null : server.getLevel(ResourceKey.create(Registries.DIMENSION, id));
    }

    // ── Persistence ─────────────────────────────────────────────────

    private CompoundTag save() {
        ListTag list = new ListTag();
        entries.forEach((uuid, entry) -> {
            CompoundTag saved = new CompoundTag();
            saved.putString("Uuid", uuid.toString());
            saved.putString("Dimension", entry.dimension);
            saved.putLong("Position", entry.position.asLong());
            saved.putLong("ReturnsAt", entry.returnsAt);
            if (entry.soul != null) saved.put("Soul", entry.soul);
            list.add(saved);
        });
        CompoundTag tag = new CompoundTag();
        tag.put("Steves", list);
        return tag;
    }

    private static LifeKeeper load(CompoundTag tag) {
        LifeKeeper keeper = new LifeKeeper();
        ListTag list = tag.getListOrEmpty("Steves");
        for (int i = 0; i < list.size(); i++) {
            CompoundTag saved = list.getCompoundOrEmpty(i);
            Entry entry = new Entry();
            entry.dimension = saved.getStringOr("Dimension", "");
            entry.position = BlockPos.of(saved.getLongOr("Position", 0L));
            entry.returnsAt = saved.getLongOr("ReturnsAt", 0L);
            entry.soul = saved.getCompound("Soul").orElse(null);
            try {
                keeper.entries.put(UUID.fromString(saved.getStringOr("Uuid", "")), entry);
            } catch (IllegalArgumentException damaged) {
                SteveMod.LOGGER.warn("Skipped a damaged entry in the list of self-directed Steves");
            }
        }
        return keeper;
    }
}
