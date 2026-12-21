package com.steve.ai.neoforge;

import com.steve.ai.SteveMod;
import com.steve.ai.command.SteveCommands;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.event.ServerEventHandler;
import com.steve.ai.gametest.SteveGameTestRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.neoforged.bus.api.IEventBus;
import net.neoforged.fml.ModContainer;
import net.neoforged.fml.common.Mod;
import net.neoforged.fml.config.ModConfig;
import net.neoforged.fml.event.lifecycle.FMLCommonSetupEvent;
import net.neoforged.neoforge.common.ModConfigSpec;
import net.neoforged.neoforge.common.NeoForge;
import net.neoforged.neoforge.event.RegisterCommandsEvent;
import net.neoforged.neoforge.event.entity.EntityAttributeCreationEvent;
import net.neoforged.neoforge.event.entity.EntityJoinLevelEvent;
import net.neoforged.neoforge.event.entity.EntityLeaveLevelEvent;
import net.neoforged.neoforge.event.server.ServerStoppedEvent;
import net.neoforged.neoforge.event.tick.ServerTickEvent;
import net.neoforged.neoforge.registries.DeferredHolder;
import net.neoforged.neoforge.registries.DeferredRegister;
import net.neoforged.neoforge.registries.RegisterEvent;

/** NeoForge entry point: registration and event wiring around the shared {@link SteveMod} core. */
@Mod(SteveMod.MODID)
public final class SteveNeoForgeMod {
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(Registries.ENTITY_TYPE, SteveMod.MODID);

    private static final DeferredHolder<EntityType<?>, EntityType<SteveEntity>> STEVE_ENTITY =
        ENTITIES.register("steve", id -> SteveMod.createSteveEntityType(ResourceKey.create(Registries.ENTITY_TYPE, id)));

    public SteveNeoForgeMod(IEventBus modBus, ModContainer container) {
        ENTITIES.register(modBus);
        SteveMod.init(STEVE_ENTITY);

        ModConfigSpec.Builder configBuilder = new ModConfigSpec.Builder();
        SteveConfig.define(new NeoForgeConfigSpecBuilder(configBuilder));
        // FML 12 renamed COMMON to LOCAL; keep the Forge file name so one config works on both loaders.
        container.registerConfig(ModConfig.Type.LOCAL, configBuilder.build(), SteveMod.MODID + "-common.toml");

        modBus.addListener(FMLCommonSetupEvent.class, event -> event.enqueueWork(SteveMod::commonSetup));
        modBus.addListener(RegisterEvent.class, SteveNeoForgeMod::registerGameTests);
        modBus.addListener(EntityAttributeCreationEvent.class,
            event -> event.put(STEVE_ENTITY.get(), SteveEntity.createAttributes().build()));

        IEventBus gameBus = NeoForge.EVENT_BUS;
        gameBus.addListener(EntityJoinLevelEvent.class,
            event -> ServerEventHandler.onEntityJoin(event.getLevel(), event.getEntity()));
        gameBus.addListener(EntityLeaveLevelEvent.class,
            event -> ServerEventHandler.onEntityLeave(event.getLevel(), event.getEntity()));
        gameBus.addListener(ServerTickEvent.Post.class, event -> ServerEventHandler.onServerTickPost());
        gameBus.addListener(RegisterCommandsEvent.class, event -> SteveCommands.register(event.getDispatcher()));
        gameBus.addListener(ServerStoppedEvent.class, event -> SteveMod.onServerStopped());
    }

    /** Registers the shared GameTest functions with the 26.3 test-function registry. */
    private static void registerGameTests(RegisterEvent event) {
        if (event.getRegistryKey() != Registries.TEST_FUNCTION) {
            return;
        }
        for (SteveGameTestRegistry.TestFunction test : SteveGameTestRegistry.collect()) {
            event.register(Registries.TEST_FUNCTION, test.id(), test::function);
        }
    }
}
