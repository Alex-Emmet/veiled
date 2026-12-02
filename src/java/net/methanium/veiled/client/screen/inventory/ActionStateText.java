package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.minecraft.network.chat.Component;

final class ActionStateText {
    private ActionStateText() {}

    static Component compact(ActionBarVisualState state) {
        return switch (state) {
            case BLOCKING_PROMPT, UNRESOLVED -> Component.literal("!");
            case SELECTED -> Component.literal("✓");
            case PASSED -> Component.literal("−");
            case AVAILABLE -> Component.empty();
        };
    }

    static Component label(ActionBarVisualState state) {
        return Component.translatable("gui.veiled.action_state." + state.name().toLowerCase(java.util.Locale.ROOT));
    }
}
