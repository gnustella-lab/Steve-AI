package com.steve.ai.forge.client;

import com.steve.ai.SteveMod;
import com.steve.ai.client.ClientEventHandler;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.ClientChatReceivedEvent;
import net.minecraftforge.event.TickEvent;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;

/** Forge client game-bus listeners: chat capture and panel key/animation ticking. */
@Mod.EventBusSubscriber(modid = SteveMod.MODID, bus = Mod.EventBusSubscriber.Bus.FORGE, value = Dist.CLIENT)
public final class ForgeClientEvents {
    private ForgeClientEvents() {
    }

    @SubscribeEvent
    public static void onChatMessage(ClientChatReceivedEvent event) {
        ClientEventHandler.onChatMessage(event.getMessage());
    }

    @SubscribeEvent
    public static void onClientTick(TickEvent.ClientTickEvent.Post event) {
        ClientEventHandler.onClientTickPost();
    }
}
