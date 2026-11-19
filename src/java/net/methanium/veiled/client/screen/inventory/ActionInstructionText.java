package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;

import net.minecraft.network.chat.Component;

final class ActionInstructionText {
    private ActionInstructionText() {}

    static ActionInstructionModel from(Component title, DiagramInteractionController interaction) {
        if (interaction.pendingSubmission()) return new ActionInstructionModel(title,
            Component.translatable("gui.veiled.submitting"), Component.empty(), true);
        if (interaction.directionPickerOpen()) return new ActionInstructionModel(title,
            Component.translatable("gui.veiled.select_direction"), Component.empty(), false);
        if (interaction.rolePickerOpen()) return new ActionInstructionModel(title,
            Component.translatable("gui.veiled.select_role"), Component.empty(), false);
        var spec = interaction.targetSpec();
        Component instruction = Component.translatable(switch (spec.kind()) {
            case PLAYER -> "gui.veiled.action.click_submit";
            case PLAYER_LIST, PLAYER_DIRECTION, PLAYER_ROLE_GUESS, GUESS_LIST -> "gui.veiled.select_player";
            case ROLE -> "gui.veiled.action.role_submit";
            case NONE -> "gui.veiled.action.no_target";
            case TEXT -> "gui.veiled.action.text_input";
        });
        Component progress = switch (spec.kind()) {
            case PLAYER_LIST, GUESS_LIST -> Component.translatable("gui.veiled.selection_range",
                interaction.selectedCount(), spec.minimumPlayers(), spec.maximumPlayers());
            default -> Component.empty();
        };
        return new ActionInstructionModel(title, instruction, progress, false);
    }
}
