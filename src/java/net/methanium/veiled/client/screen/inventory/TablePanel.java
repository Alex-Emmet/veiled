package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.diagram.DiagramInteractionController;
import net.methanium.veiled.client.screen.diagram.PlayerDiagramRenderer;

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

final class TablePanel {
    private static final int CREAM = 0xFFF3E3C3, SOFT = 0xFFB9A184, CHOSEN = 0xFF8EE07A, LINE = 0xFF6B4A2A;
    private static final int CHOICE_HEIGHT = 70, TITLE_HEIGHT = 14, ROW_HEIGHT = 22, PAGER_HEIGHT = 18, ROLE_HEIGHT = 12, GAP = 4;

    private final VeiledScreen screen;
    private final DiagramInteractionController interaction;
    private final List<ActionBarSlot> actionBarSlots = new ArrayList<>();
    private record LimitedTooltip(ActionButton button, java.util.UUID action) {}
    private final List<LimitedTooltip> limitedTooltips = new ArrayList<>();
    private final java.util.Set<String> guidanceTopics = new java.util.LinkedHashSet<>();
    private boolean visibleAbility;
    private boolean visiblePrompt;
    private Button selectorButton;
    private final List<Line> lines = new ArrayList<>();
    private int actionPage;
    private int rolePage;
    private int rolePages = 1;
    private String roleSearch = "";
    private boolean followActiveAction;

    TablePanel(VeiledScreen screen, DiagramInteractionController interaction) {
        this.screen = screen;
        this.interaction = interaction;
    }
    void clear() { lines.clear(); actionBarSlots.clear(); limitedTooltips.clear(); guidanceTopics.clear(); visibleAbility = false; visiblePrompt = false; selectorButton = null; }
    java.util.Set<String> guidanceTopics() { return java.util.Set.copyOf(guidanceTopics); }
    boolean visibleAbility() { return visibleAbility; }
    boolean visiblePrompt() { return visiblePrompt; }
    Button selectorButton() { return selectorButton; }
    java.util.Set<java.util.UUID> limitedHandles() {
        return limitedTooltips.stream().map(LimitedTooltip::action).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    void followActiveAction() { followActiveAction = true; }

    void build(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        var layout = screen.tableLayout();
        var area = layout.actions();
        List<ActionBarEntry> entries = actionBarEntries(view);
        if (interaction.rolePickerOpen() || interaction.directionPickerOpen()) {
            // A window too short for the table keeps the picker beside the seats.
            if (layout.compact()) area = new UiRect(screen.width - 158, 8, screen.width - 8, Math.max(40, layout.diagram().bottom() - 4));
            if (interaction.rolePickerOpen()) buildRoles(area, view); else buildDirections(area);
        } else if (layout.compact()) {
            exposeSelectorEntries(entries);
            if (!entries.isEmpty() || interaction.active()) addSelectorButton(area);
        } else if (interaction.active()) buildChoice(area, entries);
        else buildEntries(area, view, entries);
    }

    private static UiRect column(UiRect area, int maximum) {
        int width = Math.min(maximum, area.width()), left = (area.left() + area.right() - width) / 2;
        return new UiRect(left, area.top(), left + width, area.bottom());
    }

    private void buildChoice(UiRect area, List<ActionBarEntry> entries) {
        var column = column(area, 190);
        int top = area.top() + Math.max(0, (area.height() - CHOICE_HEIGHT) / 2);
        var entry = entries.stream().filter(this::isActiveEntry).findFirst().orElse(null);
        title(question(entry), column, top);

        var snapshot = interaction.snapshot();
        var view = ClientGameState.view();
        if (!snapshot.orderedPlayers().isEmpty() && view != null) {
            var names = snapshot.orderedPlayers().stream().map(player -> {
                String name = ClientText.playerName(view, player), role = interaction.guessedRole(player);
                return role == null ? name : Component.translatable("gui.veiled.lunatic_guess", name,
                    Component.translatable("role.veiled." + role + ".name")).getString();
            }).toList();
            lines.add(new Line(Component.literal(String.join(", ", names)), column, top + 14, CHOSEN, false, true));
        }
        hint(choiceHint(entry), column, top + 26);

        record Control(Component label, Component tooltip, boolean enabled, ActionButtonSpec spec, Runnable action) {}
        var controls = new ArrayList<Control>();
        boolean confirms = false;
        if (entry != null && entry.interactive()) {
            var specs = ActionButtonGroup.from(entry, interaction, true).buttons();
            for (var spec : specs) if (spec.operation() != ActionButtonOperation.USE && spec.operation() != ActionButtonOperation.CONFIRM)
                controls.add(new Control(shortLabel(entry, spec), spec.narration(),
                    spec.enabled() || spec.operation() == ActionButtonOperation.PASS && interaction.acceptsInput() && interaction.selectedCount() == 0, spec, () -> operate(entry, spec.operation())));
            // The empty Clear button keeps the row from moving once a choice exists.
            if (controls.isEmpty() && entry instanceof AbilityActionBarEntry ability && ability.ability().nightDecisionState() != NightDecisionState.NOT_APPLICABLE)
                controls.add(new Control(Component.translatable("gui.veiled.table.clear"), Component.translatable("tooltip.veiled.action.clear"), false, null, () -> { }));
            for (var spec : specs) if (spec.operation() == ActionButtonOperation.CONFIRM) {
                confirms = true;
                controls.add(new Control(spec.label(), spec.narration(), spec.enabled(), spec, () -> operate(entry, spec.operation())));
            }
        }
        var close = new Control(Component.translatable(confirms ? "gui.veiled.back" : "gui.veiled.table.done"),
            Component.translatable("tooltip.veiled.action.cancel"), !interaction.pendingSubmission(), null,
            () -> { interaction.cancel(); screen.rebuildTableWidgets(); });
        controls.add(confirms ? 0 : controls.size(), close);

        int width = Math.min(67, (column.width() - (controls.size() - 1) * GAP) / controls.size());
        int x = (column.left() + column.right() - controls.size() * width - (controls.size() - 1) * GAP) / 2;
        for (var control : controls) {
            var button = screen.addTableWidget(Button.builder(control.label(), ignored -> control.action().run())
                .bounds(x, top + CHOICE_HEIGHT - 20, width, 20).build());
            button.active = control.enabled();
            if (!control.tooltip().equals(control.label())) button.setTooltip(Tooltip.create(control.tooltip()));
            if (control.spec() != null) guidanceTopics.addAll(controlTopics(entry, control.spec()));
            x += width + GAP;
        }
        visibleAbility = entry instanceof AbilityActionBarEntry && entry.interactive();
        visiblePrompt = entry instanceof PromptActionBarEntry && entry.interactive();
    }

    private static Component question(ActionBarEntry entry) {
        if (entry == null) return Component.translatable("gui.veiled.nominate");
        if (entry.interactive()) {
            String id = entry instanceof AbilityActionBarEntry ability ? ability.ability().id()
                : entry instanceof PromptActionBarEntry prompt ? prompt.prompt().abilityId() : null;
            for (String suffix : new String[] {id, entry.presentationId()}) {
                String key = "gui.veiled.question." + suffix;
                if (suffix != null && net.minecraft.locale.Language.getInstance().has(key)) return Component.translatable(key);
            }
        }
        return entry.name();
    }

    private Component choiceHint(ActionBarEntry entry) {
        var spec = interaction.targetSpec();
        int count = interaction.selectedCount();
        if (interaction.pendingSubmission()) return Component.translatable("gui.veiled.submitting");
        if (interaction.snapshot().readOnly()) return Component.translatable(entry instanceof PromptActionBarEntry prompt && prompt.prompt().progress() != null
            && prompt.prompt().progress().state() == net.methanium.veiled.network.view.gameplay.participant.ChoiceViewState.RESOLVING
            ? "gui.veiled.choice.resolving" : "gui.veiled.choice.accepted");
        if (spec == null) return Component.empty();
        return switch (spec.kind()) {
            case PLAYER -> Component.translatable(count == 0 ? "gui.veiled.table.click_seat"
                : interaction.confirmsSinglePlayer() ? "gui.veiled.table.confirm_final" : "gui.veiled.table.change_seat");
            case PLAYER_LIST, GUESS_LIST -> interaction.automaticallySubmitsCompleteList() && count == spec.maximumPlayers()
                ? Component.translatable("gui.veiled.table.sending_soon")
                : Component.translatable("gui.veiled.table.click_seats", count, spec.maximumPlayers());
            case PLAYER_ROLE_GUESS, PLAYER_DIRECTION -> Component.translatable(count == 0 ? "gui.veiled.table.click_seat" : "gui.veiled.table.change_seat");
            case ROLE, NONE, TEXT -> Component.empty();
        };
    }

    private void buildEntries(UiRect area, net.methanium.veiled.network.view.gameplay.PlayerGameView view, List<ActionBarEntry> entries) {
        var observed = observedControls(view);
        int rows = entries.size() + observed.size();
        if (rows == 0) return;

        var column = column(area, 190);
        int capacity = Math.max(1, (area.height() - TITLE_HEIGHT + 2) / ROW_HEIGHT);
        if (rows > capacity) capacity = Math.max(1, (area.height() - TITLE_HEIGHT - PAGER_HEIGHT + 2) / ROW_HEIGHT);
        int pages = Math.ceilDiv(rows, capacity);
        if (followActiveAction) {
            for (int i = 0; i < entries.size(); i++) if (isActiveEntry(entries.get(i))) actionPage = i / capacity;
            followActiveAction = false;
        }
        actionPage = Math.clamp(actionPage, 0, pages - 1);

        int shown = Math.min(rows, capacity);
        int top = area.top() + Math.max(0, (area.height() - TITLE_HEIGHT - shown * ROW_HEIGHT + 2 - (pages > 1 ? PAGER_HEIGHT : 0)) / 2);
        title(Component.translatable("gui.veiled.table.actions"), column, top);
        for (int row = 0; row < capacity && actionPage * capacity + row < rows; row++) {
            int index = actionPage * capacity + row, y = top + TITLE_HEIGHT + row * ROW_HEIGHT;
            if (index >= entries.size()) {
                var control = observed.get(index - entries.size());
                var button = screen.addTableWidget(Button.builder(control.label(), ignored -> { }).bounds(column.left(), y, column.width(), 20).build());
                button.active = false;
                button.setTooltip(Tooltip.create(control.tooltip()));
                continue;
            }

            var entry = entries.get(index);
            visibleAbility |= entry instanceof AbilityActionBarEntry && entry.interactive();
            visiblePrompt |= entry instanceof PromptActionBarEntry && entry.interactive();
            var specs = ActionButtonGroup.from(entry, interaction, false).buttons();
            int side = column.width() < 160 ? 38 : 46, x = column.left();
            for (int i = 0; i < specs.size(); i++) {
                var spec = specs.get(i);
                int width = i == 0 ? column.width() - (specs.size() - 1) * (side + 2) : side;
                var button = screen.addTableWidget(new ActionButton(new UiRect(x, y, x + width, y + 20), spec,
                    i == 0 ? spec.label() : shortLabel(entry, spec), i == 0 && entry instanceof AbilityActionBarEntry ability && width >= 100
                        ? net.minecraft.resources.Identifier.fromNamespaceAndPath("veiled", "textures/gui/sprites/ui/badges/"
                            + net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.badgeIdForAbility(ability.ability().id()) + ".png") : null,
                    ignored -> operate(entry, spec.operation())));
                button.details(buttonTooltip(entry, spec));
                guidanceTopics.addAll(controlTopics(entry, spec));
                var limited = limitedHandle(entry, spec);
                if (limited != null) limitedTooltips.add(new LimitedTooltip(button, limited));
                x += width + 2;
            }
            actionBarSlots.add(new ActionBarSlot(entry, new UiRect(column.left(), y, column.right(), y + 20)));
        }
        if (pages > 1) pager(column, top + TITLE_HEIGHT + capacity * ROW_HEIGHT - 1, actionPage, pages, next -> actionPage = next);
    }

    private static Component shortLabel(ActionBarEntry entry, ActionButtonSpec spec) {
        return switch (spec.operation()) {
            case CLEAR -> Component.translatable("gui.veiled.table.clear");
            case PASS -> {
                var skip = Component.translatable("gui.veiled.table.skip");
                yield entry instanceof AbilityActionBarEntry ability && ability.ability().autoPassSecondsRemaining() > 0
                    ? skip.append(" " + ability.ability().autoPassSecondsRemaining()) : skip;
            }
            default -> spec.label();
        };
    }

    private void pager(UiRect column, int y, int page, int pages, java.util.function.IntConsumer turn) {
        for (int direction : new int[] {-1, 1}) {
            var button = screen.addTableWidget(new net.minecraft.client.gui.components.ImageButton(
                direction < 0 ? column.left() + column.width() / 2 - 38 : column.left() + column.width() / 2 + 22, y, 16, 16,
                new net.minecraft.client.gui.components.WidgetSprites(net.minecraft.resources.Identifier.fromNamespaceAndPath("veiled",
                    direction < 0 ? "ui/previous_page" : "ui/next_page")), ignored -> { turn.accept(page + direction); screen.rebuildTableWidgets(); },
                Component.translatable(direction < 0 ? "gui.veiled.previous" : "gui.veiled.next")));
            button.active = direction < 0 ? page > 0 : page + 1 < pages;
            button.visible = button.active;
        }
        lines.add(new Line(Component.literal(page + 1 + " / " + pages), column, y + 4, SOFT, false, true));
    }

    private void buildDirections(UiRect area) {
        var column = column(area, 150);
        int top = area.top() + Math.max(0, (area.height() - TITLE_HEIGHT - 3 * ROW_HEIGHT) / 2);
        title(Component.translatable("gui.veiled.select_direction"), column, top);
        int y = top + TITLE_HEIGHT;
        for (var direction : net.methanium.veiled.game.mechanics.ability.target.SeatDirection.values()) {
            String id = direction.name().toLowerCase(java.util.Locale.ROOT);
            var button = screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.direction." + id), ignored -> {
                interaction.chooseDirection(direction); screen.rebuildTableWidgets();
            }).bounds(column.left(), y, column.width(), 20).build());
            button.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction." + id)));
            y += ROW_HEIGHT;
        }
        screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> { interaction.cancel(); screen.rebuildTableWidgets(); })
            .bounds(column.left(), y, column.width(), 20).build());
    }

    void resetRoles() { rolePage = 0; roleSearch = ""; }

    private void buildRoles(UiRect area, net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        boolean heretic = view.abilities().stream().anyMatch(ability ->
            ability.instanceId().equals(interaction.activeAbilityId()) && ability.id().equals("heretic_name_role"));
        var allowed = interaction.targetSpec() == null ? null : interaction.targetSpec().allowedRoleIds();
        var reference = net.methanium.veiled.client.setup.ClientBookReferenceState.viewForMatch(view.matchId());
        var available = (reference == null ? java.util.stream.Stream.<String>empty() : reference.availableRoleIds().stream())
            .filter(role -> allowed == null || allowed.contains(role))
            .map(role -> net.methanium.veiled.client.setup.ClientBookReferenceState.role(view.matchId(), role))
            .flatMap(java.util.Optional::stream)
            .filter(role -> !heretic || !role.team().equals("BAD"))
            .toList();
        var roles = net.methanium.veiled.client.screen.setup.roster.RolePickerSearch.filter(available, roleSearch,
            role -> Component.translatable(role.name()).getString());

        var column = column(area, 230);
        int columns = column.width() >= 200 ? 2 : 1;
        java.util.UUID player = interaction.rolePlayer();
        title(player == null ? Component.translatable("gui.veiled.select_role")
            : Component.translatable("gui.veiled.table.which_role", ClientText.playerName(view, player)), column, area.top());

        var search = new net.minecraft.client.gui.components.EditBox(screen.tableFont(), column.left(), area.top() + 12, column.width(), 16,
            Component.translatable("gui.veiled.role_search"));
        search.setHint(Component.translatable("gui.veiled.role_search"));
        search.setValue(roleSearch);
        search.setResponder(value -> {
            if (value.equals(roleSearch)) return;
            roleSearch = value;
            rolePage = 0;
            int cursor = search.getCursorPosition();
            screen.rebuildTableWidgets();
            if (screen.getFocused() instanceof net.minecraft.client.gui.components.EditBox box) box.setCursorPosition(Math.min(cursor, box.getValue().length()));
        });
        screen.addTableWidget(search);
        screen.focusTable(search);

        int top = area.top() + 31, footer = area.bottom() - 16;
        int rows = Math.max(1, (footer - 1 - top) / ROLE_HEIGHT), shown = rows * columns;
        rolePages = Math.max(1, Math.ceilDiv(roles.size(), shown));
        rolePage = Math.clamp(rolePage, 0, rolePages - 1);
        String selected = player == null ? null : interaction.guessedRole(player);
        for (int cell = 0; cell < shown && rolePage * shown + cell < roles.size(); cell++) {
            var role = roles.get(rolePage * shown + cell);
            int left = column.left() + cell / rows * (column.width() / columns), y = top + cell % rows * ROLE_HEIGHT;
            var button = screen.addTableWidget(new RoleRow(new UiRect(left, y, left + column.width() / columns, y + ROLE_HEIGHT),
                Component.translatable(role.name()), role.id().equals(selected), 0xFF000000 | net.minecraft.network.chat.TextColor.fromLegacyFormat(
                    VeiledRoleText.archetypeColor(VeiledRoleText.displayArchetype(role))).getValue(),
                ignored -> { interaction.chooseRole(role.id()); screen.rebuildTableWidgets(); }));
            button.setTooltip(Tooltip.create(VeiledRoleText.roleName(role).copy().append("\n").append(VeiledRoleText.archetype(role))
                .append(" · ").append(VeiledRoleText.team(role)).append("\n")
                .append(net.methanium.veiled.client.screen.book.reference.RoleBookText.translated(role.ability()).copy().withStyle(net.minecraft.ChatFormatting.WHITE))));
        }

        boolean removable = player != null && interaction.hasGuess(player);
        screen.addTableWidget(Button.builder(Component.translatable(removable ? "gui.veiled.table.remove" : "gui.veiled.back"), ignored -> {
            if (removable) interaction.removeGuess(player); else interaction.cancelPicker();
            screen.rebuildTableWidgets();
        }).bounds(column.left(), footer, 50, 16).build());
        if (rolePages > 1) pager(new UiRect(column.left() + 54, footer, column.right(), area.bottom()), footer, rolePage, rolePages, next -> rolePage = next);
    }

    boolean scrollRoles(double amount) {
        int next = Math.clamp(rolePage - (int) Math.signum(amount), 0, rolePages - 1);
        if (!interaction.rolePickerOpen() || next == rolePage) return false;
        rolePage = next;
        screen.rebuildTableWidgets();
        return true;
    }

    private void exposeSelectorEntries(List<ActionBarEntry> entries) {
        visibleAbility = entries.stream().anyMatch(entry -> entry instanceof AbilityActionBarEntry && entry.interactive());
        visiblePrompt = entries.stream().anyMatch(entry -> entry instanceof PromptActionBarEntry && entry.interactive());
    }

    private void addSelectorButton(UiRect bounds) {
        selectorButton = screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.actions"), ignored ->
            screen.tableMinecraft().gui.setScreen(new VeiledActionSelectorScreen(screen, this::selectorControls)))
            .bounds(bounds.left(), bounds.top(), bounds.width(), bounds.height()).build());
    }

    private List<List<VeiledActionSelectorScreen.Control>> selectorControls() {
        var controls = new ArrayList<List<VeiledActionSelectorScreen.Control>>();
        var view = ClientGameState.view();
        if (view != null) for (var entry : actionBarEntries(view)) controls.add(
            ActionButtonGroup.from(entry, interaction, isActiveEntry(entry)).buttons().stream()
            .map(spec -> new VeiledActionSelectorScreen.Control(spec.narration(), buttonTooltip(entry, spec),
                spec.enabled(), () -> operate(entry, spec.operation()), controlTopics(entry, spec),
                subjectHandle(entry), spec.operation(), limitedHandle(entry, spec) != null,
                entry instanceof AbilityActionBarEntry, entry instanceof PromptActionBarEntry)).toList());
        for (var control : contextControls()) controls.add(List.of(control));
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
            resetRoles();
            interaction.activate(prompt.prompt(), false);
            followActiveAction = true;
            screen.rebuildTableWidgets();
            return;
        }
        if (!entry.interactive()) return;
        if (operation == ActionButtonOperation.USE) { activate(entry); return; }
        if (!isActiveEntry(entry)) {
            resetRoles();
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
        screen.rebuildTableWidgets();
    }

    private List<VeiledActionSelectorScreen.Control> contextControls() {
        var controls = new ArrayList<VeiledActionSelectorScreen.Control>();
        var view = ClientGameState.view();
        if (view == null) return controls;
        controls.addAll(observedControls(view));
        if (!interaction.active()) return controls;
        controls.add(new VeiledActionSelectorScreen.Control(Component.translatable("gui.veiled.cancel"),
            Component.translatable("tooltip.veiled.action.cancel"), !interaction.pendingSubmission(),
            () -> { interaction.cancel(); screen.rebuildTableWidgets(); }));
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
            case AbilityActionBarEntry ability -> { resetRoles(); interaction.useAbility(ability.ability()); }
            case PromptActionBarEntry prompt -> {
                if (isActiveEntry(entry) && (entry.targetSpec().kind() == TargetInputKind.PLAYER_LIST
                        || entry.targetSpec().kind() == TargetInputKind.GUESS_LIST)) interaction.submitDraft();
                else { resetRoles(); interaction.activate(prompt.prompt()); }
            }
            case NominationActionBarEntry nomination -> { resetRoles(); interaction.activateNomination(nomination.targetSpec()); }
            case EarlyEndActionBarEntry ignored -> interaction.callEarlyEnd();
        }
        screen.rebuildTableWidgets();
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

    /** Draws text on the table and returns true when the notes still need a tooltip. */
    boolean render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerDiagramRenderer diagram, PlayerDiagramRenderer.Notes notes) {
        var font = screen.tableFont();
        for (var line : lines) line.extract(graphics, font);
        renderExposure(graphics, mouseX, mouseY);

        var layout = screen.tableLayout();
        if (layout.compact()) return notes != null;
        boolean busy = interaction.active() || !actionBarSlots.isEmpty() || !lines.isEmpty();
        if (layout.split()) {
            int x = (layout.actions().right() + layout.notes().left()) / 2;
            graphics.fill(x, layout.table().top() + 4, x + 1, layout.table().bottom() - 4, LINE);
            if (!busy) hint(graphics, Component.translatable("gui.veiled.table.nothing"), layout.actions());
        } else if (busy) return notes != null;

        if (notes != null) return !renderNotes(graphics, diagram, notes, layout.notes());
        hint(graphics, Component.translatable("gui.veiled.table.point_at_seat"), layout.notes());
        return false;
    }

    private void hint(GuiGraphicsExtractor graphics, Component text, UiRect area) {
        var font = screen.tableFont();
        var split = font.split(text, column(area, 200).width());
        int y = (area.top() + area.bottom() - split.size() * 10) / 2;
        for (var line : split) {
            graphics.text(font, line, (area.left() + area.right() - font.width(line)) / 2, y, SOFT, true);
            y += 10;
        }
    }

    private boolean renderNotes(GuiGraphicsExtractor graphics, PlayerDiagramRenderer diagram, PlayerDiagramRenderer.Notes notes, UiRect area) {
        var font = screen.tableFont();
        var column = column(area, 190);
        diagram.extractFace(graphics, screen.tableMinecraft(), notes, column.left(), column.top());
        graphics.text(font, notes.lines().get(0).copy().withStyle(net.minecraft.ChatFormatting.BOLD), column.left() + 21, column.top(), CREAM, true);
        graphics.text(font, notes.lines().get(1), column.left() + 21, column.top() + 10, notes.alive() ? CHOSEN : 0xFFFF8A7A, true);
        graphics.fill(column.left(), column.top() + 21, column.right(), column.top() + 22, LINE);

        int y = column.top() + 26;
        for (var note : notes.lines().subList(2, notes.lines().size())) {
            if (note.getString().isEmpty()) { y += 4; continue; }
            for (var line : font.split(note, column.width())) {
                if (y + 9 > column.bottom()) return false;
                graphics.text(font, line, column.left(), y, CREAM, true);
                y += 10;
            }
        }
        return true;
    }

    private void title(Component text, UiRect column, int y) { lines.add(new Line(text, column, y, CREAM, true, true)); }

    private void hint(Component text, UiRect column, int y) {
        var split = screen.tableFont().getSplitter().splitLines(text, column.width(), net.minecraft.network.chat.Style.EMPTY);
        for (int i = 0; i < Math.min(2, split.size()); i++)
            lines.add(new Line(Component.literal(split.get(i).getString()), column, y + i * 10, SOFT, false, true));
    }

    private record Line(Component text, UiRect column, int y, int color, boolean bold, boolean shadow) {
        void extract(GuiGraphicsExtractor graphics, net.minecraft.client.gui.Font font) {
            var styled = bold ? text.copy().withStyle(net.minecraft.ChatFormatting.BOLD) : text;
            if (font.width(styled) > column.width()) styled = text;
            if (font.width(styled) > column.width()) styled = Component.literal(
                font.plainSubstrByWidth(text.getString(), column.width() - font.width("…")) + "…");
            graphics.text(font, styled, (column.left() + column.right() - font.width(styled)) / 2, y, color, shadow);
        }
    }

    private static final class RoleRow extends Button {
        private final boolean selected;
        private final int color;

        RoleRow(UiRect bounds, Component role, boolean selected, int color, OnPress press) {
            super(bounds.left(), bounds.top(), bounds.width(), bounds.height(), role, press, narration -> narration.get());
            this.selected = selected;
            this.color = color;
        }

        @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            if (isHoveredOrFocused() || selected) graphics.fill(getX(), getY(), getRight(), getBottom(), isHoveredOrFocused() ? 0xFF7A5630 : 0xFF553B20);
            graphics.fill(getX() + 4, getY() + 3, getX() + 8, getY() + 9, color);
            var font = net.minecraft.client.Minecraft.getInstance().font;
            graphics.text(font, font.plainSubstrByWidth(getMessage().getString(), getWidth() - 15), getX() + 13, getY() + 2, selected ? CHOSEN : CREAM, true);
        }
    }

    private void renderExposure(GuiGraphicsExtractor graphics, int mouseX, int mouseY) {
        if (actionBarSlots.isEmpty()) return;
        actionBarSlots.stream().map(ActionBarSlot::entry).filter(AbilityActionBarEntry.class::isInstance)
            .map(AbilityActionBarEntry.class::cast).map(AbilityActionBarEntry::ability)
            .filter(AbilityView::selectionLocked).findFirst().ifPresent(ability ->
                net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(screen, "ability.locked", ability.instanceId()));
        for (var limited : limitedTooltips) {
            if (net.methanium.veiled.client.onboarding.OnboardingActionConcepts.tooltipVisible(limited.button()))
                net.methanium.veiled.client.onboarding.OnboardingExposure.limitedAbilityVisible(limited.action());
        }
        if (screen.tableMinecraft().level != null) for (var slot : actionBarSlots) {
            var state = slot.entry().visualState();
            if (state != ActionBarVisualState.UNRESOLVED && state != ActionBarVisualState.BLOCKING_PROMPT) continue;
            var bounds = slot.bounds();
            if (bounds.contains(mouseX, mouseY) || isActiveEntry(slot.entry())
                    || screen.tableMinecraft().level.getGameTime() % 20 >= 10) continue;
            graphics.outline(bounds.left(), bounds.top(), bounds.width(), bounds.height(), 0xFFFFC44D);
        }
    }

    private boolean isActiveEntry(ActionBarEntry entry) {
        return entry instanceof AbilityActionBarEntry ability && ability.ability().instanceId().equals(interaction.activeAbilityId())
            || entry instanceof PromptActionBarEntry prompt && prompt.prompt().promptId().equals(interaction.activePromptId())
            || entry instanceof NominationActionBarEntry && interaction.snapshot().nomination();
    }

}
