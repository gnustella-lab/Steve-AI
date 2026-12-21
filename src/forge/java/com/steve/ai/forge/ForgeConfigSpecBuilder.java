package com.steve.ai.forge;

import com.steve.ai.config.ConfigSpecBuilder;
import net.minecraftforge.common.ForgeConfigSpec;

import java.util.function.Supplier;

/** Adapts {@link ForgeConfigSpec.Builder} to the shared {@link ConfigSpecBuilder} schema API. */
final class ForgeConfigSpecBuilder implements ConfigSpecBuilder {
    private final ForgeConfigSpec.Builder builder;

    ForgeConfigSpecBuilder(ForgeConfigSpec.Builder builder) {
        this.builder = builder;
    }

    @Override
    public ConfigSpecBuilder comment(String comment) {
        builder.comment(comment);
        return this;
    }

    @Override
    public ConfigSpecBuilder push(String path) {
        builder.push(path);
        return this;
    }

    @Override
    public ConfigSpecBuilder pop() {
        builder.pop();
        return this;
    }

    @Override
    public Supplier<String> define(String path, String defaultValue) {
        return builder.define(path, defaultValue);
    }

    @Override
    public Supplier<Boolean> define(String path, boolean defaultValue) {
        return builder.define(path, defaultValue);
    }

    @Override
    public Supplier<Integer> defineInRange(String path, int defaultValue, int min, int max) {
        return builder.defineInRange(path, defaultValue, min, max);
    }

    @Override
    public Supplier<Double> defineInRange(String path, double defaultValue, double min, double max) {
        return builder.defineInRange(path, defaultValue, min, max);
    }
}
