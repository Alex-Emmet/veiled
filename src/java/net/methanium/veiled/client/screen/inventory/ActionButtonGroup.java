package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;

import java.util.List;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;

record ActionButtonGroup(ActionBarEntry entry, List<ActionButtonSpec> buttons) {
    int height() { return buttons.size() * VeiledActionLayout.ACTION_HEIGHT; }

    static ActionButtonGroup from(ActionBarEntry entry, DiagramInteractionController interaction, boolean activeEntry) {
        var kind = entry.targetSpec().kind();
        boolean draft = kind == TargetInputKind.PLAYER_LIST || kind == TargetInputKind.GUESS_LIST
            || activeEntry && interaction.confirmsSinglePlayer();
        boolean enabled = entry.interactive() && !interaction.pendingSubmission();
        boolean confirm = activeEntry && draft && entry.interactive();
        var buttons = new java.util.ArrayList<ActionButtonSpec>();
        Component name = entry.name();
        boolean po = entry instanceof AbilityActionBarEntry ability && "po_kill".equals(ability.ability().id());
        boolean charge = po && entry.targetSpec().minimumPlayers() == 0 && entry.targetSpec().maximumPlayers() == 1;
        boolean passed = entry.visualState() == ActionBarVisualState.PASSED;
        boolean decisionSelected = entry.visualState() == ActionBarVisualState.SELECTED;
        boolean clear = decisionSelected && entry.interactive() && entry instanceof AbilityActionBarEntry ability
            && ability.ability().selectedTarget() != null;
        boolean charged = charge && entry instanceof AbilityActionBarEntry ability
            && ability.ability().selectedTarget() != null && ability.ability().selectedTarget().players().isEmpty();
        if (po) name = Component.translatable(charge ? "gui.veiled.po.kill" : "gui.veiled.po.charged_kill");
        TargetProgress progress = null;
        if ((entry instanceof AbilityActionBarEntry || entry instanceof PromptActionBarEntry)
                && entry.targetSpec().maximumPlayers() > 0) {
            int selected = 0;
            if (activeEntry) selected = interaction.selectedCount();
            else if (entry instanceof AbilityActionBarEntry ability && ability.ability().selectedTarget() != null) {
                var target = ability.ability().selectedTarget();
                selected = kind == TargetInputKind.GUESS_LIST ? target.guesses().size() : target.players().size();
            } else if (entry instanceof PromptActionBarEntry prompt && prompt.prompt().progress() != null
                    && prompt.prompt().progress().acceptedTarget() != null) {
                var target = prompt.prompt().progress().acceptedTarget();
                selected = kind == TargetInputKind.GUESS_LIST ? target.guesses().size() : target.players().size();
            }
            if (activeEntry || entry.visualState() != ActionBarVisualState.PASSED)
                progress = new TargetProgress(selected, entry.targetSpec().maximumPlayers());
        }
        if (!activeEntry && entry.visualState() == ActionBarVisualState.PASSED)
            name = name.copy().append(" · ").append(ActionStateText.label(ActionBarVisualState.PASSED));
        boolean viewAccepted = entry instanceof PromptActionBarEntry prompt && !prompt.interactive()
            && decisionSelected && !interaction.pendingSubmission();
        if (viewAccepted) name = Component.translatable(promptStatus((PromptActionBarEntry) entry), name);
        buttons.add(new ActionButtonSpec(confirm ? ActionButtonOperation.CONFIRM : ActionButtonOperation.USE,
            confirm ? Component.translatable("gui.veiled.confirm") : name,
            viewAccepted || enabled && !passed && (!charged || confirm) && (!confirm || interaction.canSubmit()), progress));
        if (charge) buttons.add(new ActionButtonSpec(ActionButtonOperation.CHARGE,
            Component.translatable("gui.veiled.charge"), enabled && (!activeEntry || charged)
                && (!decisionSelected || charged), null));
        else {
            boolean optional = entry instanceof AbilityActionBarEntry ability
                && ability.ability().choiceRequirement() == ChoiceRequirement.OPTIONAL
                && ability.ability().nightDecisionState() != NightDecisionState.NOT_APPLICABLE
                || entry instanceof PromptActionBarEntry prompt && prompt.interactive() && prompt.prompt().choiceRequirement() == ChoiceRequirement.OPTIONAL;
            if (optional && !po && !clear) {
                Component skip = Component.translatable("gui.veiled.skip_ability", entry.name());
                if (entry instanceof AbilityActionBarEntry ability && ability.ability().autoPassSecondsRemaining() > 0)
                    skip = skip.copy().append(" [" + ability.ability().autoPassSecondsRemaining() + "]");
                buttons.add(new ActionButtonSpec(ActionButtonOperation.PASS, skip,
                    enabled && (!activeEntry || passed) && !decisionSelected, null));
            }
        }
        if (clear) {
            buttons.add(new ActionButtonSpec(ActionButtonOperation.CLEAR,
                Component.translatable("gui.veiled.clear"), enabled, null));
        }
        return new ActionButtonGroup(entry, List.copyOf(buttons));
    }

    private static String promptStatus(PromptActionBarEntry prompt) {
        return prompt.prompt().progress().state() == net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.RESOLVING
            ? "gui.veiled.choice.resolving_button" : "gui.veiled.choice.accepted_button";
    }
}

enum ActionButtonOperation { USE, CONFIRM, PASS, CHARGE, CLEAR }

record ActionButtonSpec(ActionButtonOperation operation, Component label, boolean enabled, TargetProgress progress) {
    Component narration() {
        return progress == null ? label : label.copy().append(
            Component.literal(", ")).append(progress.description());
    }
}

record TargetProgress(int selected, int maximum) {
    Component description() { return Component.translatable("gui.veiled.selection_progress", selected, maximum); }

    Identifier sprite() {
        return maximum >= 1 && maximum <= 3 && selected >= 0 && selected <= maximum
            ? Identifier.fromNamespaceAndPath("veiled", "ui/action_progress/" + selected + "_" + maximum)
            : null;
    }
}
