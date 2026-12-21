package com.steve.ai.client;

import net.minecraft.network.chat.Component;

/** Loader-neutral client event logic; Forge/NeoForge listeners delegate here. */
public final class ClientEventHandler {
    private ClientEventHandler() {
    }

    public static void onChatMessage(Component chatMessage) {
        String message = chatMessage.getString();
        int nameEnd = message.indexOf("> ");
        if (!message.startsWith("<") || nameEnd <= 1) {
            return;
        }

        String sender = message.substring(1, nameEnd);
        if (SteveGUI.isKnownSteve(sender)) {
            SteveGUI.addSteveMessage(sender, message.substring(nameEnd + 2));
        }
    }

    public static void onClientTickPost() {
        SteveGUI.tick();

        while (KeyBindings.TOGGLE_GUI != null && KeyBindings.TOGGLE_GUI.consumeClick()) {
            var minecraft = net.minecraft.client.Minecraft.getInstance();
            // Drain queued clicks even in screens; never steal chat/edit-box input.
            if (PanelKeyPolicy.canOpen(minecraft.player != null, minecraft.gui.screen() != null)) {
                SteveGUI.toggle();
            }
        }
    }
}
