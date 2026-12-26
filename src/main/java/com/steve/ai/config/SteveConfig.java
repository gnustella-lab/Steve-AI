package com.steve.ai.config;

import com.steve.ai.autonomy.needs.AutonomousActions;

import java.util.function.Supplier;

/**
 * Centralized configuration for Steve AI.
 *
 * <p>Provides separate API key, model, and parameter fields for each supported
 * LLM provider, including custom OpenAI-compatible gateways. API keys fall back
 * to environment variables when config values are empty.</p>
 *
 * <p><b>Environment Variable Overrides:</b></p>
 * <ul>
 *   <li>{@code STEVE_OPENAI_API_KEY} → openai.apiKey</li>
 *   <li>{@code STEVE_CUSTOM_API_KEY} → custom.apiKey</li>
 *   <li>{@code STEVE_GROQ_API_KEY}   → groq.apiKey</li>
 *   <li>{@code STEVE_GEMINI_API_KEY} → gemini.apiKey</li>
 * </ul>
 *
 * <p>The schema is loader-neutral: the Forge and NeoForge entry points call
 * {@link #define(ConfigSpecBuilder)} with an adapter around their native spec builder
 * before registering the resulting spec.</p>
 *
 * @since 1.0.0
 */
public class SteveConfig {
    // ── Provider selection ──────────────────────────────────────────
    public static Supplier<String> AI_PROVIDER;

    // ── OpenAI ──────────────────────────────────────────────────────
    public static Supplier<String> OPENAI_API_KEY;
    public static Supplier<String> OPENAI_MODEL;

    // ── Custom gateway ──────────────────────────────────────────────
    public static Supplier<String> CUSTOM_BASE_URL;
    public static Supplier<String> CUSTOM_API_KEY;
    public static Supplier<String> CUSTOM_MODEL;

    // ── Groq ────────────────────────────────────────────────────────
    public static Supplier<String> GROQ_API_KEY;
    public static Supplier<String> GROQ_MODEL;

    // ── Gemini ──────────────────────────────────────────────────────
    public static Supplier<String> GEMINI_API_KEY;
    public static Supplier<String> GEMINI_MODEL;

    // ── Shared parameters ───────────────────────────────────────────
    public static Supplier<Integer> MAX_TOKENS;
    public static Supplier<Double> TEMPERATURE;

    // ── Behavior ────────────────────────────────────────────────────
    public static Supplier<Integer> ACTION_TICK_DELAY;
    public static Supplier<Boolean> ENABLE_CHAT_RESPONSES;
    public static Supplier<String> CHAT_FEEDBACK_SCOPE;
    public static Supplier<Integer> MAX_ACTIVE_STEVES;
    public static Supplier<Integer> INVENTORY_SLOTS;
    public static Supplier<Boolean> SURVIVAL_CONSTRUCTION;
    public static Supplier<Boolean> CREATIVE_CONSTRUCTION;
    public static Supplier<Boolean> ALLOW_TELEPORT;
    public static Supplier<Boolean> ALLOW_FLIGHT;

    // ── Autonomous executive ────────────────────────────────────────
    public static Supplier<Boolean> AUTONOMY_ENABLED;
    public static Supplier<Boolean> AUTONOMY_LOCAL_PLANNING;
    public static Supplier<String> AUTONOMY_MODE;
    public static Supplier<Integer> AUTONOMY_THINK_COOLDOWN_TICKS;
    public static Supplier<Integer> AUTONOMY_MAX_PLAN_HORIZON;
    public static Supplier<Integer> AUTONOMY_MAX_REPLANS_PER_GOAL;
    public static Supplier<Integer> AUTONOMY_MAX_RETRIES_PER_STEP;
    public static Supplier<Integer> AUTONOMY_MAX_LLM_CALLS_PER_GOAL;
    public static Supplier<Integer> AUTONOMY_MAX_CONSECUTIVE_FAILURES;
    public static Supplier<Integer> AUTONOMY_MAX_REPEATED_FAILURE_FINGERPRINT;
    public static Supplier<Integer> AUTONOMY_PERCEPTION_INTERVAL_TICKS;
    public static Supplier<Integer> AUTONOMY_MAX_LLM_CALLS_PER_DAY;
    public static Supplier<Integer> AUTONOMY_SEARCH_RADIUS;
    public static Supplier<Integer> AUTONOMY_SEARCH_BLOCKS_PER_TICK;

    // ── Needs and reflexes ──────────────────────────────────────────
    public static Supplier<Integer> NEED_INTERVAL_TICKS;
    public static Supplier<Integer> ANCHOR_RADIUS;
    public static Supplier<Integer> MAX_ANCHORED_STEVES;
    public static Supplier<Integer> BLOCKED_RETRY_TICKS;
    public static Supplier<Integer> MAX_BLOCKED_RETRIES;
    public static Supplier<Boolean> RESPAWN;
    public static Supplier<Integer> RESPAWN_DELAY_TICKS;
    public static Supplier<Integer> MAX_DEATHS_PER_DAY;
    public static Supplier<Boolean> LADDER;
    public static Supplier<Integer> MAX_SKILLS;
    public static Supplier<Integer> NEED_LOW;
    public static Supplier<Integer> NEED_HIGH;
    public static Supplier<Integer> NEED_RETRY_TICKS;
    public static Supplier<Integer> AUTONOMY_RADIUS;
    public static Supplier<String> AUTONOMOUS_ACTIONS;
    public static Supplier<Boolean> REFLEXES;
    public static Supplier<Integer> REFLEX_INTERVAL_TICKS;
    public static Supplier<Integer> REFLEX_FLEE_HEALTH;
    public static Supplier<Integer> REFLEX_EAT_HEALTH;

    private static boolean defined;

    /**
     * Declares every Steve AI option on the given loader builder and binds the static
     * accessors to the resulting config values. Must run once, from the mod constructor,
     * before the loader builds and registers its spec.
     */
    public static synchronized void define(ConfigSpecBuilder builder) {
        if (defined) {
            throw new IllegalStateException("SteveConfig has already been defined");
        }
        defined = true;

        // ── AI provider selection ───────────────────────────────────
        builder.comment("AI Provider Selection").push("ai");

        AI_PROVIDER = builder
            .comment("AI provider to use: 'groq' (FASTEST), 'openai', 'gemini', or 'custom'")
            .define("provider", "groq");

        MAX_TOKENS = builder
            .comment("Maximum tokens per API request (shared across providers)")
            .defineInRange("maxTokens", 8000, 100, 65536);

        TEMPERATURE = builder
            .comment("Temperature for AI responses (0.0-2.0, lower is more deterministic)")
            .defineInRange("temperature", 0.7, 0.0, 2.0);

        builder.pop();

        // ── OpenAI section ──────────────────────────────────────────
        builder.comment("OpenAI API Configuration").push("openai");

        OPENAI_API_KEY = builder
            .comment("Your OpenAI API key. Can also be set via STEVE_OPENAI_API_KEY environment variable.")
            .define("apiKey", "");

        OPENAI_MODEL = builder
            .comment("OpenAI model to use (gpt-4o, gpt-4-turbo, gpt-3.5-turbo)")
            .define("model", "gpt-4o");

        builder.pop();

        // ── Custom gateway section ──────────────────────────────────
        builder.comment("OpenAI-compatible API Configuration").push("custom");

        CUSTOM_BASE_URL = builder
            .comment("Gateway Base URL, including its API prefix, e.g. https://api.example.com/v1. A full chat completions URL also works.")
            .define("baseUrl", "");

        CUSTOM_API_KEY = builder
            .comment("Your gateway API key. Can also be set via STEVE_CUSTOM_API_KEY.")
            .define("apiKey", "");

        CUSTOM_MODEL = builder
            .comment("Model ID used by your gateway.")
            .define("model", "gpt-4o");

        builder.pop();

        // ── Groq section ────────────────────────────────────────────
        builder.comment("Groq API Configuration").push("groq");

        GROQ_API_KEY = builder
            .comment("Your Groq API key. Can also be set via STEVE_GROQ_API_KEY environment variable.")
            .define("apiKey", "");

        GROQ_MODEL = builder
            .comment("Groq model to use (openai/gpt-oss-20b, qwen/qwen3.8-27b, groq/compound)")
            .define("model", "openai/gpt-oss-20b");

        builder.pop();

        // ── Gemini section ──────────────────────────────────────────
        builder.comment("Google Gemini API Configuration").push("gemini");

        GEMINI_API_KEY = builder
            .comment("Your Gemini API key. Can also be set via STEVE_GEMINI_API_KEY environment variable.")
            .define("apiKey", "");

        GEMINI_MODEL = builder
            .comment("Gemini model to use (gemini-1.5-flash, gemini-1.5-pro, gemini-2.0-flash-exp)")
            .define("model", "gemini-1.5-flash");

        builder.pop();

        // ── Persistent autonomous executive ──────────────────────────
        builder.comment("Persistent goal-driven executive").push("autonomy");

        AUTONOMY_ENABLED = builder
            .comment("Enable the autonomous executive. OFF mode remains available for legacy behavior.")
            .define("enabled", true);

        AUTONOMY_LOCAL_PLANNING = builder
            .comment("Plan simple craft, smelt and gather goals locally before consulting the LLM")
            .define("localPlanning", true);

        AUTONOMY_MODE = builder
            .comment("Autonomy mode: OFF, GOAL_DRIVEN, or PROACTIVE")
            .define("mode", "GOAL_DRIVEN");

        AUTONOMY_THINK_COOLDOWN_TICKS = builder
            .comment("Minimum ticks between autonomous planning requests")
            .defineInRange("thinkCooldownTicks", 40, 1, 2_400);

        AUTONOMY_MAX_PLAN_HORIZON = builder
            .comment("Maximum number of actions returned in one receding planning horizon")
            .defineInRange("maxPlanHorizon", 4, 1, 16);

        AUTONOMY_MAX_REPLANS_PER_GOAL = builder
            .comment("Maximum autonomous replans for one goal")
            .defineInRange("maxReplansPerGoal", 8, 0, 128);

        AUTONOMY_MAX_RETRIES_PER_STEP = builder
            .comment("Maximum deterministic retries for one plan step")
            .defineInRange("maxRetriesPerStep", 3, 0, 32);

        AUTONOMY_MAX_LLM_CALLS_PER_GOAL = builder
            .comment("Maximum LLM calls charged to one goal")
            .defineInRange("maxLlmCallsPerGoal", 12, 0, 128);

        AUTONOMY_MAX_CONSECUTIVE_FAILURES = builder
            .comment("Maximum consecutive failures before a goal is blocked")
            .defineInRange("maxConsecutiveFailures", 5, 1, 32);

        AUTONOMY_MAX_REPEATED_FAILURE_FINGERPRINT = builder
            .comment("Maximum repeats of the same strategy fingerprint")
            .defineInRange("maxRepeatedFailureFingerprint", 2, 1, 16);

        AUTONOMY_PERCEPTION_INTERVAL_TICKS = builder
            .comment("Minimum ticks between bounded perception snapshots")
            .defineInRange("perceptionIntervalTicks", 20, 1, 1_200);

        AUTONOMY_MAX_LLM_CALLS_PER_DAY = builder
            .comment("Maximum LLM calls of one PROACTIVE Steve per game day, across all of his goals")
            .defineInRange("maxLlmCallsPerDay", 24, 0, 1_024);

        AUTONOMY_SEARCH_RADIUS = builder
            .comment("Default distance in blocks at which Steve can find resources in loaded chunks")
            .defineInRange("searchRadius", 32, 8, 64);

        AUTONOMY_SEARCH_BLOCKS_PER_TICK = builder
            .comment("Blocks one Steve may read per tick while searching (4096 is one chunk section)")
            .defineInRange("searchBlocksPerTick", 4_096, 256, 65_536);

        NEED_INTERVAL_TICKS = builder
            .comment("PROACTIVE mode: ticks between checks of health, food, shelter, tools and space")
            .defineInRange("needIntervalTicks", 100, 20, 24_000);

        NEED_LOW = builder
            .comment("A need below this score (0-100) becomes a goal")
            .defineInRange("needLow", 40, 1, 100);

        NEED_HIGH = builder
            .comment("The goal is done when the need reaches this score. Keep it above needLow.")
            .defineInRange("needHigh", 70, 1, 100);

        NEED_RETRY_TICKS = builder
            .comment("Ticks before Steve tries again to satisfy a need that he had to give up on")
            .defineInRange("needRetryTicks", 2_400, 100, 72_000);

        AUTONOMY_RADIUS = builder
            .comment("How far from home a self-directed Steve may gather, hunt and explore")
            .defineInRange("autonomyRadius", 128, 16, 1_024);

        AUTONOMOUS_ACTIONS = builder
            .comment("Comma-separated actions a Steve may start on his own. The LLM cannot change this list.")
            .define("autonomousActions", AutonomousActions.DEFAULT);

        ANCHOR_RADIUS = builder
            .comment("Chunks around a PROACTIVE Steve that stay loaded without players. The outer two do not tick.")
            .defineInRange("anchorRadius", 4, 2, 8);

        MAX_ANCHORED_STEVES = builder
            .comment("How many PROACTIVE Steves may keep their chunks loaded at the same time (0 = none)")
            .defineInRange("maxAnchoredSteves", 4, 0, 50);

        BLOCKED_RETRY_TICKS = builder
            .comment("PROACTIVE mode: ticks before a blocked order is tried again. Doubles with every retry.")
            .defineInRange("blockedRetryTicks", 2_400, 100, 72_000);

        MAX_BLOCKED_RETRIES = builder
            .comment("How often a blocked order is tried again (0 = never)")
            .defineInRange("maxBlockedRetries", 3, 0, 10);

        RESPAWN = builder
            .comment("A PROACTIVE Steve comes back home after death, without the items he dropped")
            .define("respawn", true);

        RESPAWN_DELAY_TICKS = builder
            .comment("Ticks between death and return")
            .defineInRange("respawnDelayTicks", 600, 100, 24_000);

        MAX_DEATHS_PER_DAY = builder
            .comment("After more deaths than this in one game day, Steve returns the next day")
            .defineInRange("maxDeathsPerDay", 3, 1, 100);

        LADDER = builder
            .comment("When all needs are met, work towards the next advancement that Steve knows a way to")
            .define("advancementLadder", true);

        MAX_SKILLS = builder
            .comment("Plans that worked are remembered and reused instead of asking the LLM again (0 = off)")
            .defineInRange("maxSkills", 64, 0, 1_024);

        REFLEXES = builder
            .comment("Let Steve flee, fight back and eat without waiting for a plan")
            .define("reflexes", true);

        REFLEX_INTERVAL_TICKS = builder
            .comment("Ticks between reflex checks")
            .defineInRange("reflexIntervalTicks", 10, 1, 200);

        REFLEX_FLEE_HEALTH = builder
            .comment("Steve runs from an attacker at or below this health")
            .defineInRange("fleeHealth", 6, 0, 20);

        REFLEX_EAT_HEALTH = builder
            .comment("Steve eats carried food at or below this health when nothing is attacking him")
            .defineInRange("eatHealth", 14, 0, 20);

        builder.pop();

        // ── Behavior section ────────────────────────────────────────
        builder.comment("Steve Behavior Configuration").push("behavior");

        ACTION_TICK_DELAY = builder
            .comment("Ticks between action checks (20 ticks = 1 second)")
            .defineInRange("actionTickDelay", 20, 1, 100);

        ENABLE_CHAT_RESPONSES = builder
            .comment("Allow Steves to respond in chat")
            .define("enableChatResponses", true);

        CHAT_FEEDBACK_SCOPE = builder
            .comment("Who receives operational Steve chat: controller (default), owner, authorized, or broadcast. Broadcast is never implicit.")
            .define("chatFeedbackScope", "controller");

        MAX_ACTIVE_STEVES = builder
            .comment("Maximum number of Steves that can be active simultaneously")
            .defineInRange("maxActiveSteves", 10, 1, 50);

        INVENTORY_SLOTS = builder
            .comment("Inventory slots for newly created Steves. Existing larger inventories are preserved.")
            .defineInRange("inventorySlots", 27, 9, 54);

        SURVIVAL_CONSTRUCTION = builder
            .comment("When true, building consumes items from Steve's inventory.")
            .define("survivalConstruction", true);

        CREATIVE_CONSTRUCTION = builder
            .comment("When true, blocks are placed without consuming items from inventory.")
            .define("creativeConstruction", false);

        ALLOW_TELEPORT = builder
            .comment("Global hard gate for Steve teleport capability. Per-Steve capability is also required.")
            .define("allowTeleport", false);

        ALLOW_FLIGHT = builder
            .comment("Global hard gate for Steve flight capability. Per-Steve capability is also required.")
            .define("allowFlight", false);

        builder.pop();
    }

    // ── Environment variable helpers ─────────────────────────────────

    /**
     * Resolves the effective API key for a provider, checking config first
     * then falling back to environment variables.
     *
     * @param configValue  The config value (may be empty)
     * @param envVarName   Environment variable name to check as fallback
     * @return The resolved API key, or empty string if not set anywhere
     */
    public static String resolveApiKey(String configValue, String envVarName) {
        if (configValue != null && !configValue.isBlank()) {
            return configValue.trim();
        }
        String envValue = System.getenv(envVarName);
        return (envValue != null && !envValue.isBlank()) ? envValue.trim() : "";
    }

    /**
     * Returns the effective OpenAI API key (config → env var fallback).
     */
    public static String getOpenAIApiKey() {
        return resolveApiKey(OPENAI_API_KEY.get(), "STEVE_OPENAI_API_KEY");
    }

    public static String getCustomApiKey() {
        return resolveApiKey(CUSTOM_API_KEY.get(), "STEVE_CUSTOM_API_KEY");
    }

    /**
     * Returns the effective Groq API key (config → env var fallback).
     */
    public static String getGroqApiKey() {
        return resolveApiKey(GROQ_API_KEY.get(), "STEVE_GROQ_API_KEY");
    }

    /**
     * Returns the effective Gemini API key (config → env var fallback).
     */
    public static String getGeminiApiKey() {
        return resolveApiKey(GEMINI_API_KEY.get(), "STEVE_GEMINI_API_KEY");
    }
}
