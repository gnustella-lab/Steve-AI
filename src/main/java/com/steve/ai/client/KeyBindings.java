package com.steve.ai.client;

import com.mojang.blaze3d.platform.InputConstants;
import com.steve.ai.SteveMod;
import net.minecraft.client.KeyMapping;
import net.minecraft.resources.Identifier;

/** Steve key mappings; the loader registers the category and mapping it creates here. */
public final class KeyBindings {

    public static final String KEY_CATEGORY = "key.categories.steve";

    public static final Identifier CATEGORY_ID = Identifier.fromNamespaceAndPath(SteveMod.MODID, "panel");

    public static KeyMapping TOGGLE_GUI;

    private KeyBindings() {
    }

    public static KeyMapping createToggleGui(KeyMapping.Category category) {
        TOGGLE_GUI = new KeyMapping(
            "key.steve.toggle_gui",
            InputConstants.KEY_GRAVE, // SDL scancode of the grave/backtick key
            category
        );
        return TOGGLE_GUI;
    }
}
