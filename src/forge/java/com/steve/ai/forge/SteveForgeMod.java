package com.steve.ai.forge;

import com.steve.ai.SteveMod;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.gametest.SteveGameTestRegistry;
import net.minecraft.core.registries.Registries;
import net.minecraft.world.entity.EntityType;
import net.minecraftforge.common.ForgeConfigSpec;
import net.minecraftforge.eventbus.api.bus.BusGroup;
import net.minecraftforge.fml.common.Mod;
import net.minecraftforge.fml.config.ModConfig;
import net.minecraftforge.fml.event.lifecycle.FMLCommonSetupEvent;
import net.minecraftforge.fml.javafmlmod.FMLJavaModLoadingContext;
import net.minecraftforge.event.entity.EntityAttributeCreationEvent;
import net.minecraftforge.registries.DeferredRegister;
import net.minecraftforge.registries.ForgeRegistries;
import net.minecraftforge.registries.RegisterEvent;
import net.minecraftforge.registries.RegistryObject;

/** Forge entry point: registration and mod-bus wiring around the shared {@link SteveMod} core. */
@Mod(SteveMod.MODID)
public class SteveForgeMod {
    private static final DeferredRegister<EntityType<?>> ENTITIES =
        DeferredRegister.create(ForgeRegistries.ENTITY_TYPES, SteveMod.MODID);

    private static final RegistryObject<EntityType<SteveEntity>> STEVE_ENTITY = ENTITIES.register("steve",
        () -> SteveMod.createSteveEntityType(ENTITIES.key("steve")));

    public SteveForgeMod(FMLJavaModLoadingContext context) {
        BusGroup modBusGroup = context.getModBusGroup();

        ENTITIES.register(modBusGroup);
        SteveMod.init(STEVE_ENTITY);

        ForgeConfigSpec.Builder configBuilder = new ForgeConfigSpec.Builder();
        SteveConfig.define(new ForgeConfigSpecBuilder(configBuilder));
        context.registerConfig(ModConfig.Type.COMMON, configBuilder.build());

        FMLCommonSetupEvent.getBus(modBusGroup).addListener(this::commonSetup);
        RegisterEvent.getBus(modBusGroup).addListener(this::registerGameTests);
        EntityAttributeCreationEvent.BUS.addListener(this::entityAttributes);
    }

    private void commonSetup(final FMLCommonSetupEvent event) {
        event.enqueueWork(SteveMod::commonSetup);
    }

    /** Registers the shared GameTest functions with the 26.3 test-function registry. */
    private void registerGameTests(RegisterEvent event) {
        if (event.getRegistryKey() != Registries.TEST_FUNCTION) {
            return;
        }
        for (SteveGameTestRegistry.TestFunction test : SteveGameTestRegistry.collect()) {
            event.register(Registries.TEST_FUNCTION, test.id(), test::function);
        }
    }

    private void entityAttributes(EntityAttributeCreationEvent event) {
        event.put(STEVE_ENTITY.get(), SteveEntity.createAttributes().build());
    }
}
