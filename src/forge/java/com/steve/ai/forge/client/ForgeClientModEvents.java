package com.steve.ai.forge.client;

import com.steve.ai.SteveMod;
import com.steve.ai.client.ClientSetup;
import com.steve.ai.client.KeyBindings;
import com.steve.ai.client.SteveGUI;
import net.minecraft.client.KeyMapping;
import net.minecraftforge.api.distmarker.Dist;
import net.minecraftforge.client.event.AddGuiOverlayLayersEvent;
import net.minecraftforge.client.event.EntityRenderersEvent;
import net.minecraftforge.client.event.RegisterKeyMappingsEvent;
import net.minecraftforge.client.gui.overlay.ForgeLayeredDraw;
import net.minecraftforge.eventbus.api.listener.SubscribeEvent;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.event.lifecycle.FMLClientSetupEvent;

/** Forge client mod-bus listeners: renderer, key mapping and HUD layer registration. */
@Mod.EventBusSubscriber(modid = SteveMod.MODID, bus = Mod.EventBusSubscriber.Bus.MOD, value = Dist.CLIENT)
public final class ForgeClientModEvents {
    private ForgeClientModEvents() {
    }

    @SubscribeEvent
    public static void onClientSetup(FMLClientSetupEvent event) {
        event.enqueueWork(() -> AddGuiOverlayLayersEvent.BUS.addListener(layers -> layers.getLayeredDraw().addAbove(
            SteveGUI.OVERLAY_ID,
            ForgeLayeredDraw.HOTBAR_AND_DECOS,
            (graphics, delta) -> SteveGUI.renderOverlay(graphics))));
    }

    @SubscribeEvent
    public static void registerRenderers(EntityRenderersEvent.RegisterRenderers event) {
        event.registerEntityRenderer(SteveMod.STEVE_ENTITY.get(), ClientSetup::createSteveRenderer);
    }

    @SubscribeEvent
    public static void registerKeys(RegisterKeyMappingsEvent event) {
        KeyMapping.Category category = KeyMapping.Category.register(KeyBindings.CATEGORY_ID);
        event.register(KeyBindings.createToggleGui(category));
    }
}
