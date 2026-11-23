package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookText;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Locale;

import net.minecraft.network.chat.Component;
import net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;
import net.methanium.veiled.network.view.gameplay.participant.PendingPromptView;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;

sealed interface ActionBarEntry permits AbilityActionBarEntry, PromptActionBarEntry, NominationActionBarEntry, EarlyEndActionBarEntry {
    Component name();
    Component description();
    String presentationId();
    TargetSpec targetSpec();
    ActionBarVisualState visualState();
    String shortLabel();
    boolean interactive();

    static String shortLabel(String id, Component name) {
        String key = "gui.veiled.action_short." + id;
        String label = net.minecraft.locale.Language.getInstance().has(key) ? Component.translatable(key).getString() : name.getString();
        return label.substring(0, Math.min(2, label.length())).toUpperCase(Locale.ROOT);
    }
}

enum ActionBarVisualState { AVAILABLE, UNRESOLVED, SELECTED, PASSED, BLOCKING_PROMPT }

record AbilityActionBarEntry(AbilityView ability) implements ActionBarEntry {
    @Override public Component name() { return Component.translatable(ability.name()); }
    @Override public Component description() { return RoleBookText.translated(ability.description()); }
    @Override public String presentationId() { return ability.presentationId(); }
    @Override public TargetSpec targetSpec() { return ability.targetSpec(); }
    @Override public ActionBarVisualState visualState() {
        return switch (ability.nightDecisionState()) {
            case UNRESOLVED -> ActionBarVisualState.UNRESOLVED;
            case SELECTED -> ActionBarVisualState.SELECTED;
            case PASSED -> ActionBarVisualState.PASSED;
            case NOT_APPLICABLE -> ActionBarVisualState.AVAILABLE;
        };
    }
    @Override public String shortLabel() { return ActionBarEntry.shortLabel(ability.id(), name()); }
    @Override public boolean interactive() { return ability.availableNow() && !ability.selectionLocked(); }
}

record PromptActionBarEntry(PendingPromptView prompt) implements ActionBarEntry {
    @Override public Component name() {
        return prompt.abilityName() == null ? Component.literal("?") : Component.translatable(prompt.abilityName());
    }
    @Override public Component description() {
        return prompt.abilityDescription() == null ? Component.empty() : RoleBookText.translated(prompt.abilityDescription());
    }
    @Override public String presentationId() { return prompt.presentationId(); }
    @Override public TargetSpec targetSpec() { return prompt.targetSpec(); }
    @Override public ActionBarVisualState visualState() {
        if (prompt.progress() != null
                && prompt.progress().state() != net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.AWAITING_INPUT)
            return ActionBarVisualState.SELECTED;
        return prompt.choiceRequirement() == ChoiceRequirement.REQUIRED
            ? ActionBarVisualState.BLOCKING_PROMPT : ActionBarVisualState.UNRESOLVED;
    }
    @Override public String shortLabel() {
        String id = prompt.abilityId();
        return id == null ? "?" : ActionBarEntry.shortLabel(id, name());
    }
    @Override public boolean interactive() { return prompt.canAnswer(); }
}

record NominationActionBarEntry(NominationView nomination) implements ActionBarEntry {
    @Override public Component name() { return Component.translatable("gui.veiled.nominate"); }
    @Override public Component description() { return Component.translatable("gui.veiled.nominate.description"); }
    @Override public String presentationId() { return "nominate"; }
    @Override public TargetSpec targetSpec() { return nomination.targetSpec(); }
    @Override public ActionBarVisualState visualState() { return ActionBarVisualState.AVAILABLE; }
    @Override public String shortLabel() { return "N"; }
    @Override public boolean interactive() { return true; }
}

record EarlyEndActionBarEntry() implements ActionBarEntry {
    @Override public Component name() { return Component.translatable("gui.veiled.call_early_end"); }
    @Override public Component description() { return Component.translatable("gui.veiled.call_early_end.description"); }
    @Override public String presentationId() { return "early_end"; }
    @Override public TargetSpec targetSpec() { return TargetSpec.none(); }
    @Override public ActionBarVisualState visualState() { return ActionBarVisualState.AVAILABLE; }
    @Override public String shortLabel() { return "E"; }
    @Override public boolean interactive() { return true; }
}

record ActionBarSlot(ActionBarEntry entry, UiRect bounds) {}
