package com.steve.ai;

import com.mojang.logging.LogUtils;
import com.steve.ai.action.CollaborativeBuildManager;
import com.steve.ai.action.ResourceReservationBoard;
import com.steve.ai.di.SimpleServiceContainer;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.entity.SteveManager;
import com.steve.ai.llm.async.LLMCache;
import com.steve.ai.llm.resilience.LLMFallbackHandler;
import com.steve.ai.memory.StructureRegistry;
import com.steve.ai.plugin.ActionRegistry;
import com.steve.ai.plugin.PluginManager;
import com.steve.ai.security.PermissionManager;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.entity.EntityType;
import net.minecraft.world.entity.MobCategory;
import org.slf4j.Logger;

import java.util.Objects;
import java.util.function.Supplier;

/**
 * Loader-neutral core of the mod.
 *
 * <p>The Forge ({@code com.steve.ai.forge.SteveForgeMod}) and NeoForge
 * ({@code com.steve.ai.neoforge.SteveNeoForgeMod}) entry points own registration and
 * event wiring, and delegate every lifecycle step to this class.</p>
 */
public final class SteveMod {
    public static final String MODID = "steve";
    public static final Logger LOGGER = LogUtils.getLogger();

    private static volatile Supplier<EntityType<SteveEntity>> steveEntityType;

    /** Registered Steve entity type; bound by the active loader during mod construction. */
    public static final Supplier<EntityType<SteveEntity>> STEVE_ENTITY = () ->
        Objects.requireNonNull(steveEntityType, "Steve entity type has not been registered").get();

    private static SteveManager steveManager;

    /** Shared LLM cache across all Steves (thread-safe). */
    private static final LLMCache sharedLLMCache = new LLMCache();

    /** Shared fallback handler across all Steves (thread-safe). */
    private static final LLMFallbackHandler sharedFallbackHandler = new LLMFallbackHandler();

    /** Shared dependency container used by plugins and every action context. */
    private static volatile SimpleServiceContainer serviceContainer;

    private SteveMod() {
    }

    /** Called from the loader mod constructor with the loader's registry handle. */
    public static void init(Supplier<EntityType<SteveEntity>> registeredSteveEntityType) {
        steveEntityType = Objects.requireNonNull(registeredSteveEntityType);
        steveManager = new SteveManager();
    }

    /** Builds the Steve entity type for the loader's deferred registry. */
    public static EntityType<SteveEntity> createSteveEntityType(ResourceKey<EntityType<?>> key) {
        return EntityType.Builder.of(SteveEntity::new, MobCategory.CREATURE)
            .sized(0.6F, 1.8F)
            .clientTrackingRange(10)
            .build(key);
    }

    /** Common setup; the loader runs it on the main thread via enqueueWork. */
    public static void commonSetup() {
        SimpleServiceContainer services = new SimpleServiceContainer();
        services.register(LLMCache.class, sharedLLMCache);
        services.register(LLMFallbackHandler.class, sharedFallbackHandler);
        serviceContainer = services;
        PluginManager.getInstance().loadPlugins(ActionRegistry.getInstance(), services);
    }

    public static void onServerStopped() {
        // Os mundos já foram descarregados, portanto limpamos somente estado global em memória.
        steveManager.clearTracking();
        StructureRegistry.clear();
        CollaborativeBuildManager.clearAllBuilds();
        ResourceReservationBoard.getInstance().clear();
        PermissionManager.getInstance().clear();
        PluginManager.getInstance().unloadPlugins();
        ActionRegistry.getInstance().clear();
    }

    public static SteveManager getSteveManager() {
        return steveManager;
    }

    /** Returns the shared LLM cache used by all TaskPlanners. */
    public static LLMCache getSharedLLMCache() {
        return sharedLLMCache;
    }

    /** Returns the shared fallback handler used by all TaskPlanners. */
    public static LLMFallbackHandler getSharedFallbackHandler() {
        return sharedFallbackHandler;
    }

    public static SimpleServiceContainer getServiceContainer() {
        return serviceContainer;
    }
}
