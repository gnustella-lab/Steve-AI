package com.steve.ai.forge;

import com.steve.ai.SteveMod;
import com.steve.ai.command.SteveCommands;
import com.steve.ai.event.ServerEventHandler;
import net.minecraftforge.event.RegisterCommandsEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.event.entity.EntityJoinLevelEvent;
import net.minecraftforge.event.entity.EntityLeaveLevelEvent;
import net.minecraftforge.event.server.ServerStoppedEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Forge game-bus listeners; logic lives in the loader-neutral handlers. */
@Mod.EventBusSubscriber(modid = SteveMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE)
public final class ForgeServerEvents {
    private ForgeServerEvents() {
    }

    @SubscribeEvent
    public static void onEntityJoin(EntityJoinLevelEvent event) {
        ServerEventHandler.onEntityJoin(event.getLevel(), event.getEntity());
    }

    @SubscribeEvent
    public static void onEntityLeave(EntityLeaveLevelEvent event) {
        ServerEventHandler.onEntityLeave(event.getLevel(), event.getEntity());
    }

    @SubscribeEvent
    public static void onServerTick(TickEvent.ServerTickEvent.Post event) {
        ServerEventHandler.onServerTickPost(event.server());
    }

    @SubscribeEvent
    public static void onCommandRegister(RegisterCommandsEvent event) {
        SteveCommands.register(event.getDispatcher());
    }

    @SubscribeEvent
    public static void onServerStopped(ServerStoppedEvent event) {
        SteveMod.onServerStopped();
    }
}
