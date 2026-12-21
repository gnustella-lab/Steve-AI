package com.steve.ai.neoforge.client;

import com.steve.ai.SteveMod;
import com.steve.ai.client.ClientEventHandler;
import com.steve.ai.client.ClientSetup;
import com.steve.ai.client.KeyBindings;
import com.steve.ai.client.SteveGUI;
import net.minecraft.client.KeyMapping;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.common.Mod;
import net.neoforged.neoforge.client.event.ClientChatReceivedEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;
import net.neoforged.neoforge.client.event.EntityRenderersEvent;
import net.neoforged.neoforge.client.event.RegisterGuiLayersEvent;
import net.neoforged.neoforge.client.event.RegisterKeyMappingsEvent;
import net.neoforged.neoforge.client.gui.VanillaGuiLayers;
import net.neoforged.neoforge.common.NeoForge;

/** NeoForge client entry point: renderer, key mapping, HUD layer and client tick wiring. */
@Mod(value = SteveMod.MODID, dist = Dist.CLIENT)
public final class SteveNeoForgeClient {
    private static final KeyMapping.Category KEY_CATEGORY = new KeyMapping.Category(KeyBindings.CATEGORY_ID);

    public SteveNeoForgeClient(IEventBus modBus) {
        modBus.addListener(EntityRenderersEvent.RegisterRenderers.class,
            event -> event.registerEntityRenderer(SteveMod.STEVE_ENTITY.get(), ClientSetup::createSteveRenderer));
        modBus.addListener(RegisterKeyMappingsEvent.class, event -> {
            event.registerCategory(KEY_CATEGORY);
            event.register(KeyBindings.createToggleGui(KEY_CATEGORY));
        });
        modBus.addListener(RegisterGuiLayersEvent.class, event -> event.registerAbove(
            VanillaGuiLayers.HOTBAR,
            SteveGUI.OVERLAY_ID,
            (graphics, deltaTracker) -> SteveGUI.renderOverlay(graphics)));

        NeoForge.EVENT_BUS.addListener(ClientChatReceivedEvent.class,
            event -> ClientEventHandler.onChatMessage(event.getMessage()));
        NeoForge.EVENT_BUS.addListener(ClientTickEvent.Post.class, event -> ClientEventHandler.onClientTickPost());
    }
}
