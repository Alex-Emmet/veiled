package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;

import net.methanium.veiled.client.presentation.*;
import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.ArrayList;
import java.util.List;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.presentation.ClientText;
import net.methanium.veiled.game.mechanics.action.night.NightDecisionState;
import net.methanium.veiled.game.mechanics.ability.target.TargetInputKind;
import net.methanium.veiled.network.view.gameplay.participant.AbilityView;

final class VeiledActionRail {
    private final VeiledScreen screen;
    private final DiagramInteractionController interaction;
    private final Runnable resetRolePickerState;
    private final List<ActionBarSlot> actionBarSlots = new ArrayList<>();
    private record LimitedTooltip(ActionButton button, java.util.UUID action) {}
    private final List<LimitedTooltip> limitedTooltips = new ArrayList<>();
    private final java.util.Set<String> guidanceTopics = new java.util.LinkedHashSet<>();
    private boolean visibleAbility;
    private boolean visiblePrompt;
    private Button selectorButton;
    private int actionPage;
    private boolean followActiveAction;

    VeiledActionRail(VeiledScreen screen, DiagramInteractionController interaction, Runnable resetRolePickerState) {
        this.screen = screen;
        this.interaction = interaction;
        this.resetRolePickerState = resetRolePickerState;
    }
    void clear() { actionBarSlots.clear(); limitedTooltips.clear(); guidanceTopics.clear(); visibleAbility = false; visiblePrompt = false; selectorButton = null; }
    java.util.Set<String> guidanceTopics() { return java.util.Set.copyOf(guidanceTopics); }
    boolean visibleAbility() { return visibleAbility; }
    boolean visiblePrompt() { return visiblePrompt; }
    Button selectorButton() { return selectorButton; }
    java.util.Set<java.util.UUID> limitedHandles() {
        return limitedTooltips.stream().map(LimitedTooltip::action).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    void followActiveAction() { followActiveAction = true; }

    void build(UiRect rail, net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        List<ActionBarEntry> entries = actionBarEntries(view);
        if (screen.railLayout().compact()) {
            exposeSelectorEntries(entries);
            if (!entries.isEmpty() || interaction.active()) addSelectorButton(rail, true);
            return;
        }
        var context = contextControls();
        boolean compactContext = !VeiledActionLayout.contextFits(rail, context.size())
            || VeiledActionLayout.contextTop(rail, context.size()) - rail.top() < 26;
        int count = compactContext && !context.isEmpty() ? 1 : context.size();
        var grid = VeiledActionLayout.calculateGrid(rail, count);
        if (grid.pageSize() == 0 && (count > 0 && VeiledActionLayout.contextTop(rail, count) < rail.top() + 26)) {
            exposeSelectorEntries(entries);
            addSelectorButton(new UiRect(rail.left(), Math.max(0, rail.top()), rail.right(), Math.max(0, rail.top()) + 20), true);
            return;
        }
        if (compactContext && !context.isEmpty()) {
            addSelectorButton(VeiledActionLayout.contextSlot(rail, 1, 0), true);
        } else {
            for (int i = 0; i < context.size(); i++) {
                var control = context.get(i);
                var bounds = VeiledActionLayout.contextSlot(rail, count, i);
                var button = screen.addRailWidget(Button.builder(control.label(), ignored -> control.action().run())
                    .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build());
                button.active = control.enabled();
                button.setTooltip(Tooltip.create(control.tooltip()));
            }
        }
        if (entries.isEmpty()) return;
        var groups = entries.stream().map(entry -> ActionButtonGroup.from(entry, interaction, isActiveEntry(entry))).toList();
        List<List<ActionButtonGroup>> paginated = grid.pageSize() == 0 ? List.of()
            : VeiledActionLayout.paginate(groups, grid.bounds().height(), ActionButtonGroup::height);
        if (paginated.isEmpty()) {
            exposeSelectorEntries(entries);
            addSelectorButton(new UiRect(rail.left(), rail.top(), rail.right(), rail.top() + 20), false);
            return;
        }
        int pages = paginated.size();
        if (followActiveAction) {
            for (int i = 0; i < pages; i++) {
                if (paginated.get(i).stream().anyMatch(group -> isActiveEntry(group.entry()))) actionPage = i;
            }
            followActiveAction = false;
        }
        actionPage = Math.clamp(actionPage, 0, pages - 1);
        var visible = paginated.get(actionPage);
        for (int i = 0; i < visible.size(); i++) {
            var group = visible.get(i);
            if (group.entry().interactive()) {
                visibleAbility |= group.entry() instanceof AbilityActionBarEntry;
                visiblePrompt |= group.entry() instanceof PromptActionBarEntry;
            }
            for (int j = 0; j < group.buttons().size(); j++) {
                var spec = group.buttons().get(j);
                guidanceTopics.addAll(controlTopics(group.entry(), spec));
                var bounds = VeiledActionLayout.groupButtonSlot(grid.bounds(), visible, i, j);
                var button = screen.addRailWidget(new ActionButton(bounds, spec,
                    ignored -> operate(group.entry(), spec.operation())));
                button.setTooltip(Tooltip.create(buttonTooltip(group.entry(), spec)));
                var limited = limitedHandle(group.entry(), spec);
                if (limited != null) limitedTooltips.add(new LimitedTooltip(button, limited));
            }
            var first = VeiledActionLayout.groupButtonSlot(grid.bounds(), visible, i, 0);
            actionBarSlots.add(new ActionBarSlot(group.entry(),
                new UiRect(first.left(), first.top(), first.right(), first.top() + group.height())));
        }
        if (pages > 1) {
            int y = grid.bounds().bottom();
            var previous = screen.addRailWidget(Button.builder(Component.literal("‹"), ignored -> { actionPage--; screen.rebuildRailWidgets(); })
                .bounds(rail.left(), y, rail.width() / 2 - 1, 20).build());
            previous.active = actionPage > 0;
            var next = screen.addRailWidget(Button.builder(Component.literal("›"), ignored -> { actionPage++; screen.rebuildRailWidgets(); })
                .bounds(rail.left() + rail.width() / 2 + 1, y, rail.width() / 2 - 1, 20).build());
            next.active = actionPage + 1 < pages;
            var tooltip = Tooltip.create(Component.translatable("gui.veiled.action_page", actionPage + 1, pages));
            previous.setTooltip(tooltip);
            next.setTooltip(tooltip);
        }
    }

    private void exposeSelectorEntries(List<ActionBarEntry> entries) {
        visibleAbility = entries.stream().anyMatch(entry -> entry instanceof AbilityActionBarEntry && entry.interactive());
        visiblePrompt = entries.stream().anyMatch(entry -> entry instanceof PromptActionBarEntry && entry.interactive());
    }

    private void addSelectorButton(UiRect bounds, boolean includeContext) {
        selectorButton = screen.addRailWidget(Button.builder(Component.translatable("gui.veiled.actions"), ignored ->
            screen.railMinecraft().gui.setScreen(new VeiledActionSelectorScreen(screen, () -> selectorControls(includeContext))))
            .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build());
    }

    private List<List<VeiledActionSelectorScreen.Control>> selectorControls(boolean includeContext) {
        var controls = new ArrayList<List<VeiledActionSelectorScreen.Control>>();
        var view = ClientGameState.view();
        if (view != null) for (var entry : actionBarEntries(view)) controls.add(
            ActionButtonGroup.from(entry, interaction, isActiveEntry(entry)).buttons().stream()
            .map(spec -> new VeiledActionSelectorScreen.Control(spec.narration(), buttonTooltip(entry, spec),
                spec.enabled(), () -> operate(entry, spec.operation()), controlTopics(entry, spec),
                subjectHandle(entry), spec.operation(), limitedHandle(entry, spec) != null,
                entry instanceof AbilityActionBarEntry, entry instanceof PromptActionBarEntry)).toList());
        if (includeContext) for (var control : contextControls()) controls.add(List.of(control));
        else if (view != null) for (var control : observedControls(view)) controls.add(List.of(control));
        return controls;
    }

    private java.util.Set<String> controlTopics(ActionBarEntry entry, ActionButtonSpec spec) {
        if (!spec.enabled()) return java.util.Set.of();
        var topics = new java.util.LinkedHashSet<String>();
        if (entry instanceof AbilityActionBarEntry ability) {
            topics.addAll(net.methanium.veiled.client.onboarding.OnboardingActionConcepts.visible(ability.ability(), isActiveEntry(entry)));
            if (spec.operation() == ActionButtonOperation.USE && entry.targetSpec().kind() == TargetInputKind.NONE) topics.add("ability.immediate");
            if (spec.operation() == ActionButtonOperation.PASS) topics.add("ability.skip");
            if (spec.operation() == ActionButtonOperation.CHARGE) topics.add("ability.charge");
            if (entry.visualState() == ActionBarVisualState.SELECTED) topics.add("ability.selected");
        } else if (entry instanceof PromptActionBarEntry prompt) {
            topics.addAll(net.methanium.veiled.client.onboarding.OnboardingActionConcepts.visiblePrompt(prompt.prompt()));
        }
        return java.util.Set.copyOf(topics);
    }

    private java.util.UUID limitedHandle(ActionBarEntry entry, ActionButtonSpec spec) {
        return spec.enabled() && spec.operation() == ActionButtonOperation.USE
                && entry instanceof AbilityActionBarEntry ability && ability.ability().usesRemaining() >= 0
            ? ability.ability().instanceId() : null;
    }

    private java.util.UUID subjectHandle(ActionBarEntry entry) {
        return switch (entry) {
            case AbilityActionBarEntry ability -> ability.ability().instanceId();
            case PromptActionBarEntry prompt -> prompt.prompt().promptId();
            default -> null;
        };
    }

    private List<VeiledActionSelectorScreen.Control> observedControls(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        for (var choice : view.roleState().observedLunaticDecisions()) {
            var summary = LunaticDecisionText.summary(view, choice);
            controls.add(new VeiledActionSelectorScreen.Control(summary, summary, false, () -> {}));
        }
        return controls;
    }

    private Component buttonTooltip(ActionBarEntry entry, ActionButtonSpec spec) {
        if (spec.operation() == ActionButtonOperation.CLEAR) return Component.translatable("tooltip.veiled.action.clear");
        return spec.narration().copy().append("\n").append(actionTooltip(entry));
    }

    private void operate(ActionBarEntry entry, ActionButtonOperation operation) {
        if (interaction.pendingSubmission()) return;
        if (operation == ActionButtonOperation.USE && entry instanceof PromptActionBarEntry prompt
                && !prompt.interactive() && prompt.prompt().progress() != null
                && prompt.visualState() == ActionBarVisualState.SELECTED) {
            resetRolePickerState.run();
            interaction.activate(prompt.prompt(), false);
            followActiveAction = true;
            screen.rebuildRailWidgets();
            return;
        }
        if (!entry.interactive()) return;
        if (operation == ActionButtonOperation.USE) { activate(entry); return; }
        if (!isActiveEntry(entry)) {
            resetRolePickerState.run();
            switch (entry) {
                case AbilityActionBarEntry ability -> interaction.activate(ability.ability(), false);
                case PromptActionBarEntry prompt -> interaction.activate(prompt.prompt(), false);
                default -> { return; }
            }
        }
        switch (operation) {
            case CONFIRM -> interaction.submitDraft();
            case PASS -> interaction.pass();
            case CHARGE -> interaction.charge();
            case CLEAR -> interaction.clear();
            case USE -> { }
        }
        followActiveAction = true;
        screen.rebuildRailWidgets();
    }

    private List<VeiledActionSelectorScreen.Control> contextControls() {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        var view = ClientGameState.view();
        if (view == null) return controls;
        controls.addAll(observedControls(view));
        if (!interaction.active()) return controls;
        controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.cancel"),
            Component.translatable("tooltip.veiled.action.cancel"), !interaction.pendingSubmission(),
            () -> { interaction.cancel(); screen.rebuildRailWidgets(); }));
        return controls;
    }

    private List<ActionBarEntry> actionBarEntries(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        List<ActionBarEntry> result = new ArrayList<>();
        view.abilities().stream().filter(AbilityView::manual)
            .filter(ability -> ability.availableNow() || ability.selectedTarget() != null
                || ability.nightDecisionState() == NightDecisionState.PASSED
                || ability.nightDecisionState() == NightDecisionState.UNRESOLVED)
            .map(AbilityActionBarEntry::new).forEach(result::add);
        view.prompts().stream().filter(prompt -> prompt.canAnswer() || prompt.progress() != null)
            .map(PromptActionBarEntry::new).forEach(result::add);
        if (view.nomination().available()) result.add(new NominationActionBarEntry(view.nomination()));
        if (view.earlyEndVote().canCall()) result.add(new EarlyEndActionBarEntry());
        result.sort(java.util.Comparator.comparingInt(entry -> switch (entry.visualState()) {
            case BLOCKING_PROMPT -> 0;
            case UNRESOLVED -> 1;
            case AVAILABLE -> 2;
            case SELECTED -> 3;
            case PASSED -> 4;
        }));
        return List.copyOf(result);
    }

    private void activate(ActionBarEntry entry) {
        if (!entry.interactive() || interaction.pendingSubmission()) return;
        followActiveAction = true;
        switch (entry) {
            case AbilityActionBarEntry ability -> { resetRolePickerState.run(); interaction.useAbility(ability.ability()); }
            case PromptActionBarEntry prompt -> {
                if (isActiveEntry(entry) && (entry.targetSpec().kind() == TargetInputKind.PLAYER_LIST
                        || entry.targetSpec().kind() == TargetInputKind.GUESS_LIST)) interaction.submitDraft();
                else { resetRolePickerState.run(); interaction.activate(prompt.prompt()); }
            }
            case NominationActionBarEntry nomination -> { resetRolePickerState.run(); interaction.activateNomination(nomination.targetSpec()); }
            case EarlyEndActionBarEntry ignored -> interaction.callEarlyEnd();
        }
        screen.rebuildRailWidgets();
    }

    private Component actionTooltip(ActionBarEntry entry) {
        var text = entry.name().copy().withStyle(net.minecraft.ChatFormatting.GOLD, net.minecraft.ChatFormatting.BOLD);
        text.append(Component.literal("\n"));
        text.append(entry.description().copy().withStyle(net.minecraft.ChatFormatting.WHITE));
        text.append("\n").append(ActionStateText.label(entry.visualState()).copy().withStyle(net.minecraft.ChatFormatting.GRAY));
        switch (entry) {
            case AbilityActionBarEntry abilityEntry -> {
                AbilityView ability = abilityEntry.ability();
                text.append(Component.literal("\n\n"));
                text.append(ClientText.count(ability.usesRemaining(), "gui.veiled.uses_remaining")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
                text.append(Component.literal("\n"));
                boolean required = ability.choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED;
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
                if (ability.nightDecisionState() != NightDecisionState.NOT_APPLICABLE) {
                    text.append(Component.literal("\n"));
                    text.append(Component.translatable(decisionTranslationKey(ability.nightDecisionState()))
                        .withStyle(decisionColor(ability.nightDecisionState())));
                }
            }
            case PromptActionBarEntry promptEntry -> {
                var progress = promptEntry.prompt().progress();
                if (progress != null) {
                    text.append("\n").append(Component.translatable(progress.timingTranslationKey()));
                    if (progress.inputDeadline() != null)
                        text.append("\n").append(Component.translatable(progress.inputDeadline().expiryTranslationKey()));
                    if (progress.state() != net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.AWAITING_INPUT) {
                        text.append("\n").append(Component.translatable(progress.state()
                            == net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.RESOLVING
                            ? "gui.veiled.choice.resolving" : "gui.veiled.choice.accepted"));
                        if (progress.acceptedTarget() != null) {
                            var target = progress.acceptedTarget().toDomain();
                            var view = ClientGameState.view();
                            if (view != null && !target.explicitPlayers().isEmpty())
                                text.append("\n").append(Component.translatable("gui.veiled.choice.accepted_target",
                                    target.explicitPlayers().stream().map(player -> ClientText.playerName(view, player))
                                        .collect(java.util.stream.Collectors.joining(", "))));
                        }
                    }
                }
                boolean required = promptEntry.prompt().choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED;
                text.append(Component.literal("\n\n"));
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
            }
            case NominationActionBarEntry nomination -> {
                text.append(Component.literal("\n\n"));
                text.append(ClientText.count(nomination.nomination().remainingNominations(), "gui.veiled.nominations_remaining").withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            case EarlyEndActionBarEntry ignored -> { }
        }
        return text;
    }

    private static net.minecraft.ChatFormatting decisionColor(NightDecisionState state) {
        return switch (state) {
            case UNRESOLVED -> net.minecraft.ChatFormatting.YELLOW;
            case SELECTED -> net.minecraft.ChatFormatting.GREEN;
            case PASSED, NOT_APPLICABLE -> net.minecraft.ChatFormatting.GRAY;
        };
    }

    private static String decisionTranslationKey(NightDecisionState state) {
        return switch (state) {
            case UNRESOLVED -> "gui.veiled.decision.unresolved";
            case SELECTED -> "gui.veiled.decision.selected";
            case PASSED -> "gui.veiled.decision.passed";
            case NOT_APPLICABLE -> throw new IllegalArgumentException("No visible decision state");
        };
    }

    void render(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (actionBarSlots.isEmpty()) return;
        actionBarSlots.stream().map(ActionBarSlot::entry).filter(AbilityActionBarEntry.class::isInstance)
            .map(AbilityActionBarEntry.class::cast).map(AbilityActionBarEntry::ability)
            .filter(AbilityView::selectionLocked).findFirst().ifPresent(ability ->
                net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(screen, "ability.locked", ability.instanceId()));
        for (var limited : limitedTooltips) {
            if (net.methanium.veiled.client.onboarding.OnboardingActionConcepts.tooltipVisible(limited.button()))
                net.methanium.veiled.client.onboarding.OnboardingExposure.limitedAbilityVisible(limited.action());
        }
        if (screen.railMinecraft().level != null) for (var slot : actionBarSlots) {
            var state = slot.entry().visualState();
            if (state != ActionBarVisualState.UNRESOLVED && state != ActionBarVisualState.BLOCKING_PROMPT) continue;
            var bounds = slot.bounds();
            if (bounds.contains(mouseX, mouseY) || isActiveEntry(slot.entry())
                    || screen.railMinecraft().level.getGameTime() % 20 >= 10) continue;
            graphics.outline(bounds.left(), bounds.top(), bounds.width(), bounds.height(), 0xFFFFC44D);
        }
        UiRect rail = screen.railLayout().actionRail();
        Component label = Component.translatable("gui.veiled.actions_header");
        int y = Math.max(rail.top(), actionBarSlots.getFirst().bounds().top() - screen.railFont().lineHeight - 4);
        graphics.text(screen.railFont(), label, rail.left() + (rail.width() - screen.railFont().width(label)) / 2,
            y, 0xFFFFFFFF, true);
    }

    private boolean isActiveEntry(ActionBarEntry entry) {
        return entry instanceof AbilityActionBarEntry ability && ability.ability().instanceId().equals(interaction.activeAbilityId())
            || entry instanceof PromptActionBarEntry prompt && prompt.prompt().promptId().equals(interaction.activePromptId())
            || entry instanceof NominationActionBarEntry && interaction.snapshot().nomination();
    }

}
