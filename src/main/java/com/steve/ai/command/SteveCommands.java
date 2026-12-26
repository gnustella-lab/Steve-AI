package com.steve.ai.command;

import com.mojang.brigadier.CommandDispatcher;
import com.mojang.brigadier.arguments.StringArgumentType;
import com.mojang.brigadier.context.CommandContext;
import com.steve.ai.SteveMod;
import com.steve.ai.autonomy.AutonomyMode;
import com.steve.ai.autonomy.life.LifeKeeper;
import com.steve.ai.autonomy.life.LifeRecord;
import com.steve.ai.config.SteveConfig;
import com.steve.ai.entity.SteveEntity;
import com.steve.ai.entity.SteveManager;
import com.steve.ai.llm.OpenAIEndpoint;
import com.steve.ai.plugin.PluginManager;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.commands.Commands;
import net.minecraft.commands.SharedSuggestionProvider;
import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.phys.Vec3;

import java.util.Arrays;
import java.util.Locale;
import java.util.UUID;
import java.util.stream.Collectors;

public class SteveCommands {
    
        /** 26.3 replaced integer permission levels with named permissions; use operator status. */
    private static boolean isAdmin(CommandSourceStack source) {
        if (source.getPlayer() == null) {
            return true; // server console and command blocks
        }
        return source.getServer().getPlayerList().isOp(
            new net.minecraft.server.players.NameAndId(source.getPlayer().getGameProfile()));
    }
public static void register(CommandDispatcher<CommandSourceStack> dispatcher) {
        dispatcher.register(Commands.literal("steve")
            .then(Commands.literal("spawn")
                .requires(SteveCommands::isAdmin)
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::spawnSteve)))
            .then(Commands.literal("remove")
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::removeSteve)))
            .then(Commands.literal("list")
                .executes(SteveCommands::listSteves))
            .then(Commands.literal("stop")
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::stopSteve)))
            .then(Commands.literal("pause")
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::pauseSteve)))
            .then(Commands.literal("resume")
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::resumeSteve)))
            .then(Commands.literal("mode")
                .then(Commands.argument("name", StringArgumentType.string())
                    .then(Commands.argument("mode", StringArgumentType.word())
                        .suggests((context, builder) -> SharedSuggestionProvider.suggest(
                            Arrays.stream(AutonomyMode.values()).map(mode -> mode.name().toLowerCase(Locale.ROOT)),
                            builder))
                        .executes(SteveCommands::setMode))))
            .then(Commands.literal("tell")
                .then(Commands.argument("name", StringArgumentType.string())
                    .then(Commands.argument("command", StringArgumentType.greedyString())
                        .executes(SteveCommands::tellSteve))))
            .then(Commands.literal("goal")
                .then(Commands.argument("name", StringArgumentType.string())
                    .then(Commands.argument("command", StringArgumentType.greedyString())
                        .executes(SteveCommands::tellSteve))))
            .then(Commands.literal("report")
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::reportLife)))
            .then(Commands.literal("status")
                .executes(SteveCommands::showStatus)
                .then(Commands.argument("name", StringArgumentType.string())
                    .executes(SteveCommands::showSteveStatus)))
        );
    }

    /**
     * /steve status - Displays system diagnostics.
     */
    private static int showStatus(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();

        // Provider
        String provider = SteveConfig.AI_PROVIDER.get();
        source.sendSuccess(() -> Component.literal("§6=== Steve AI Status ==="), false);

        // LLM provider config
        source.sendSuccess(() -> Component.literal(
            "§eProvider: §f" + provider + "  §emaxTokens: §f" + SteveConfig.MAX_TOKENS.get() +
            "  §etemperature: §f" + SteveConfig.TEMPERATURE.get()), false);

        // API key status per provider
        boolean openaiKey = !SteveConfig.getOpenAIApiKey().isBlank();
        boolean groqKey = !SteveConfig.getGroqApiKey().isBlank();
        boolean geminiKey = !SteveConfig.getGeminiApiKey().isBlank();
        boolean customKey = !SteveConfig.getCustomApiKey().isBlank();
        source.sendSuccess(() -> Component.literal(
            "§eKeys: §fopenai=" + (openaiKey ? "§aconfigured" : "§cmissing") +
            "§f  groq=" + (groqKey ? "§aconfigured" : "§cmissing") +
            "§f  gemini=" + (geminiKey ? "§aconfigured" : "§cmissing") +
            "§f  custom=" + (customKey ? "§aconfigured" : "§cmissing")), false);
        if ("custom".equalsIgnoreCase(provider)) {
            boolean validUrl = OpenAIEndpoint.fromBaseUrl(SteveConfig.CUSTOM_BASE_URL.get()) != null;
            source.sendSuccess(() -> Component.literal(
                "§eCustom Base URL: §f" + (validUrl ? "§aconfigured" : "§cmissing or invalid")), false);
        }

        // Provider health check via shared LLM cache
        var cache = SteveMod.getSharedLLMCache();
        if (cache != null) {
            var stats = cache.getStats();
            source.sendSuccess(() -> Component.literal(
                "§eCache: §f" + cache.size() + " entries, " +
                String.format("%.0f%% hit rate", stats.hitRate() * 100) +
                " (" + stats.hitCount() + " hits / " + stats.missCount() + " misses)"), false);
        }

        // Active Steves
        SteveManager manager = SteveMod.getSteveManager();
        source.sendSuccess(() -> Component.literal(
            "§eActive Steves: §f" + manager.getActiveCount() + " / " + SteveConfig.MAX_ACTIVE_STEVES.get()), false);

        // Plugin info
        PluginManager pluginManager = PluginManager.getInstance();
        if (pluginManager.isInitialized()) {
            source.sendSuccess(() -> Component.literal(
                "§ePlugins: §f" + pluginManager.getPluginCount() + " loaded (" +
                String.join(", ", pluginManager.getLoadedPluginIds()) + ")"), false);
        }

        return 1;
    }

    private static int spawnSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        
        ServerLevel serverLevel = source.getLevel();
        if (serverLevel == null) {
            source.sendFailure(Component.literal("Command must be run on server"));
            return 0;
        }

        SteveManager manager = SteveMod.getSteveManager();
        
        Vec3 sourcePos = source.getPosition();
        if (source.getEntity() != null) {
            Vec3 lookVec = source.getEntity().getLookAngle();
            sourcePos = sourcePos.add(lookVec.x * 3, 0, lookVec.z * 3);
        } else {
            sourcePos = sourcePos.add(3, 0, 0);
        }
        Vec3 spawnPos = sourcePos;
        
        UUID ownerUuid = source.getEntity() instanceof ServerPlayer player ? player.getUUID() : null;
        SteveEntity steve = manager.spawnSteve(serverLevel, spawnPos, name, ownerUuid);
        if (steve != null) {
            source.sendSuccess(() -> Component.literal("Spawned Steve: " + name), true);
            return 1;
        } else {
            source.sendFailure(Component.literal(
                "Failed to spawn Steve. Name may already exist or max limit reached."));
            return 0;
        }
    }

    private static int removeSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        
        SteveManager manager = SteveMod.getSteveManager();
        SteveEntity steve = manager.getSteve(name);
        if (steve == null) {
            // A dead Steve has no body to check ownership on, so only administrators may cancel his return.
            if (isAdmin(source) && LifeKeeper.of(source.getServer()).forgetDead(name)) {
                source.sendSuccess(() -> Component.literal(name + " will not come back"), false);
                return 1;
            }
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
        if (!canControl(source, steve)) {
            return 0;
        }
        if (manager.removeSteve(name)) {
            source.sendSuccess(() -> Component.literal("Removed Steve: " + name), false);
            return 1;
        } else {
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
    }

    private static int listSteves(CommandContext<CommandSourceStack> context) {
        CommandSourceStack source = context.getSource();
        SteveManager manager = SteveMod.getSteveManager();
        
        var names = manager.getSteveNames();
        if (names.isEmpty()) {
            source.sendSuccess(() -> Component.literal("No active Steves"), false);
        } else {
            source.sendSuccess(() -> Component.literal(
                "Active Steves (" + names.size() + "): " + String.join(", ", names)), false);
        }
        return 1;
    }

    private static int stopSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        
        SteveManager manager = SteveMod.getSteveManager();
        SteveEntity steve = manager.getSteve(name);
        
        if (steve != null) {
            if (!canControl(source, steve)) {
                return 0;
            }
            steve.getAutonomyController().stop();
            source.sendSuccess(() -> Component.literal("Stopped Steve: " + name), false);
            return 1;
        } else {
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
    }

    private static int pauseSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        SteveEntity steve = SteveMod.getSteveManager().getSteve(name);
        if (steve == null || !canControl(source, steve)) return 0;
        steve.getAutonomyController().pause();
        source.sendSuccess(() -> Component.literal("Paused Steve: " + name), false);
        return 1;
    }

    private static int resumeSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        SteveEntity steve = SteveMod.getSteveManager().getSteve(name);
        if (steve == null || !canControl(source, steve)) return 0;
        steve.getAutonomyController().resume();
        source.sendSuccess(() -> Component.literal("Resumed Steve: " + name), false);
        return 1;
    }

    private static int setMode(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        SteveEntity steve = SteveMod.getSteveManager().getSteve(name);
        if (steve == null) {
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
        if (!canControl(source, steve)) return 0;
        AutonomyMode mode = AutonomyMode.tryParse(StringArgumentType.getString(context, "mode"));
        if (mode == null) {
            source.sendFailure(Component.literal("Unknown mode. Use off, goal_driven or proactive."));
            return 0;
        }
        if (!SteveConfig.AUTONOMY_ENABLED.get()) {
            source.sendFailure(Component.literal("Autonomy is disabled in the server config."));
            return 0;
        }
        steve.getAutonomyController().setMode(mode);
        source.sendSuccess(() -> Component.literal(name + " is now " + mode.name().toLowerCase(Locale.ROOT)
            + (mode == AutonomyMode.PROACTIVE ? ". Home is here." : ".")), false);
        return 1;
    }

    private static int tellSteve(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        String command = StringArgumentType.getString(context, "command");
        CommandSourceStack source = context.getSource();
        
        SteveManager manager = SteveMod.getSteveManager();
        SteveEntity steve = manager.getSteve(name);
        
        if (steve != null) {
            if (!canControl(source, steve)) {
                return 0;
            }
            // The command already runs on the server thread. Only the HTTP request is asynchronous.
            UUID controllerUuid = source.getEntity() instanceof ServerPlayer player ? player.getUUID() : null;
            steve.getAutonomyController().submitUserGoal(command, controllerUuid);
            source.sendSuccess(() -> Component.literal("Goal submitted to " + name + ": " + command), false);
            
            return 1;
        } else {
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
    }

    private static int showSteveStatus(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        SteveEntity steve = SteveMod.getSteveManager().getSteve(name);
        if (steve == null) {
            context.getSource().sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
        if (!canControl(context.getSource(), steve)) return 0;
        context.getSource().sendSuccess(() -> Component.literal(
            "§e" + steve.getSteveName() + "§f " + steve.getAutonomyController().getStatusSummary()), false);
        return 1;
    }

    /** /steve report <name> - what a Steve has been through so far, also while he is dead. */
    private static int reportLife(CommandContext<CommandSourceStack> context) {
        String name = StringArgumentType.getString(context, "name");
        CommandSourceStack source = context.getSource();
        SteveEntity steve = SteveMod.getSteveManager().getSteve(name);
        if (steve != null && !canControl(source, steve)) return 0;
        LifeRecord life = steve != null ? steve.getMemory().getLife()
            : isAdmin(source) ? LifeKeeper.of(source.getServer()).findDead(name) : null;
        if (life == null) {
            source.sendFailure(Component.literal("Steve not found: " + name));
            return 0;
        }
        source.sendSuccess(() -> Component.literal(name + (steve == null ? " (dead): " : ": ") + life.summary()
            + "\n" + life.getAdvancements().stream().sorted().collect(Collectors.joining(", "))), false);
        return 1;
    }

    private static boolean canControl(CommandSourceStack source, SteveEntity steve) {
        boolean administrator = isAdmin(source);
        UUID playerUuid = source.getEntity() instanceof ServerPlayer player ? player.getUUID() : null;
        if (steve.canBeControlledBy(playerUuid, administrator)) {
            return true;
        }
        source.sendFailure(Component.literal("You are not authorized to control Steve: " + steve.getSteveName()));
        return false;
    }
}

