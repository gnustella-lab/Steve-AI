package com.steve.ai.event;

import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.life.LifeKeeper;
import com.steve.ai.entity.SteveEntity;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.Level;

/** Loader-neutral server event logic; Forge/NeoForge listeners delegate here. */
public final class ServerEventHandler {
    private ServerEventHandler() {
    }

    public static void onEntityJoin(Level level, Entity entity) {
        if (!level.isClientSide() && entity instanceof SteveEntity steve) {
            SteveMod.getSteveManager().registerSteve(steve);
        }
    }

    public static void onEntityLeave(Level level, Entity entity) {
        if (!level.isClientSide() && entity instanceof SteveEntity steve) {
            SteveMod.getSteveManager().unregisterSteve(steve);
        }
    }

    public static void onServerTickPost(MinecraftServer server) {
        LifeKeeper.tick(server);
        for (SteveEntity steve : SteveMod.getSteveManager().getActiveSteves()) {
            steve.ensureServerTick();
        }
    }
}
