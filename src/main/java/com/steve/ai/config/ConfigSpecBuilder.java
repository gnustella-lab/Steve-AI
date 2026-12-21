package com.steve.ai.config;

import java.util.function.Supplier;

/**
 * Loader-neutral view of the Forge/NeoForge config spec builders.
 *
 * <p>Both {@code ForgeConfigSpec.Builder} and NeoForge's {@code ModConfigSpec.Builder}
 * expose the same NightConfig-backed API. Each loader module adapts its builder to this
 * interface so {@link SteveConfig} can declare its schema once.</p>
 */
public interface ConfigSpecBuilder {
    ConfigSpecBuilder comment(String comment);

    ConfigSpecBuilder push(String path);

    ConfigSpecBuilder pop();

    Supplier<String> define(String path, String defaultValue);

    Supplier<Boolean> define(String path, boolean defaultValue);

    Supplier<Integer> defineInRange(String path, int defaultValue, int min, int max);

    Supplier<Double> defineInRange(String path, double defaultValue, double min, double max);
}
