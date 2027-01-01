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
    private static final int CREAM = 0xFFF3E3C3, SOFT = 0xFFB9A184, CHOSEN = 0xFF8EE07A, AMBER = 0xFFFFC44D;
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
    /** Lines that make room for the player under the pointer. */
    private final List<Line> details = new ArrayList<>();
    private record CardFace(java.util.UUID player, int x, int y) {}
    private final List<CardFace> faces = new ArrayList<>();
    private UiRect finalButton;
    private int actionPage;
    private int rolePage;
    private int rolePages = 1;
    private String roleSearch = "";
    private boolean followActiveAction;
    private java.util.UUID picked;
    private boolean meeting;
    private boolean built;

    TablePanel(VeiledScreen screen, DiagramInteractionController interaction) {
        this.screen = screen;
        this.interaction = interaction;
    }
    void clear() { lines.clear(); details.clear(); faces.clear(); finalButton = null; actionBarSlots.clear(); limitedTooltips.clear(); guidanceTopics.clear(); visibleAbility = false; visiblePrompt = false; selectorButton = null; }
    java.util.Set<String> guidanceTopics() { return java.util.Set.copyOf(guidanceTopics); }
    boolean visibleAbility() { return visibleAbility; }
    boolean visiblePrompt() { return visiblePrompt; }
    Button selectorButton() { return selectorButton; }
    java.util.Set<java.util.UUID> limitedHandles() {
        return limitedTooltips.stream().map(LimitedTooltip::action).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    /** A player clicked before any card. */
    java.util.UUID picked() { return picked; }
    boolean meeting() { return meeting; }
    void followActiveAction() { followActiveAction = true; }

    void build(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        var layout = screen.tableLayout();
        var area = layout.actions();
        List<ActionBarEntry> entries = actionBarEntries(view);
        if (layout.rows() != null && !built) openSingle(entries);
        built = true;
        if (interaction.active() || layout.rows() == null || entries.stream().noneMatch(TablePanel::takesPlayer)
            || view.players().stream().noneMatch(player -> player.id().equals(picked))) picked = null;
        meeting = layout.rows() != null && MeetingPanel.voting(view) && !interaction.pendingSubmission()
            && entries.stream().noneMatch(ActionBarEntry::interactive);
        if (meeting) {
            interaction.cancel();
            return;
        }

        if (interaction.rolePickerOpen() || interaction.directionPickerOpen()) {
            // A window too short for the table keeps the picker beside the seats.
            if (layout.compact()) area = new UiRect(screen.width - 158, 8, screen.width - 8, Math.max(40, layout.diagram().bottom() - 4));
            if (interaction.rolePickerOpen()) buildRoles(area, layout.rows(), view); else buildDirections(area, layout.rows());
        } else if (layout.rows() != null) {
            buildCards(layout.rows(), view, entries);
        } else if (layout.compact()) {
            exposeSelectorEntries(entries);
            if (!entries.isEmpty() || interaction.active()) addSelectorButton(area);
        } else if (interaction.active()) buildChoice(area, entries);
        else buildEntries(area, view, entries);
    }

    private static boolean takesPlayer(ActionBarEntry entry) {
        return entry.interactive() && entry.visualState() != ActionBarVisualState.PASSED && switch (entry.targetSpec().kind()) {
            case PLAYER, PLAYER_LIST, PLAYER_ROLE_GUESS, PLAYER_DIRECTION, GUESS_LIST -> true;
            case NONE, ROLE, TEXT -> false;
        };
    }

    /** The only action is already open when the table appears. Closing it keeps it closed. */
    private void openSingle(List<ActionBarEntry> entries) {
        if (interaction.active()) return;
        var open = entries.stream().filter(ActionBarEntry::interactive)
            .filter(entry -> entry.targetSpec().kind() != TargetInputKind.TEXT)
            .filter(entry -> entry.visualState() != ActionBarVisualState.PASSED)
            .filter(entry -> ActionButtonGroup.from(entry, interaction, false).buttons().stream().anyMatch(ActionButtonSpec::enabled))
            .toList();
        if (open.size() != 1 || open.getFirst() instanceof EarlyEndActionBarEntry) return;
        begin(open.getFirst());
    }

    private void begin(ActionBarEntry entry) {
        resetRoles();
        switch (entry) {
            case AbilityActionBarEntry ability -> interaction.activate(ability.ability(), false);
            case PromptActionBarEntry prompt -> interaction.activate(prompt.prompt(), false);
            case NominationActionBarEntry nomination -> interaction.activateNomination(nomination.targetSpec());
            case EarlyEndActionBarEntry ignored -> { return; }
        }
        followActiveAction = true;
    }

    /** Picks a player before an action, or lets go of them again. */
    boolean pick(java.util.UUID player) {
        var view = ClientGameState.view();
        if (player == null || view == null || interaction.active() || screen.tableLayout().rows() == null
            || actionBarEntries(view).stream().noneMatch(TablePanel::takesPlayer)) return false;
        picked = player.equals(picked) ? null : player;
        screen.rebuildTableWidgets();
        return true;
    }

    private static UiRect column(UiRect area, int maximum) {
        int width = Math.min(maximum, area.width()), left = (area.left() + area.right() - width) / 2;
        return new UiRect(left, area.top(), left + width, area.bottom());
    }

    private void buildChoice(UiRect area, List<ActionBarEntry> entries) {
        var column = column(area, 190);
        int top = area.top() + Math.max(0, (area.height() - CHOICE_HEIGHT) / 2);
        var entry = entries.stream().filter(this::isActiveEntry).findFirst().orElse(null);
        title(heading(entry), column, top);
        var status = status(entry);
        for (int i = 0; i < Math.min(2, status.size()); i++)
            lines.add(new Line(status.get(i).text(), column, top + 14 + 12 * i, status.get(i).color(), false, true));
        buttons(entry, column, top + CHOICE_HEIGHT - 20, 20, 67);
        visibleAbility = entry instanceof AbilityActionBarEntry && entry.interactive();
        visiblePrompt = entry instanceof PromptActionBarEntry && entry.interactive();
    }

    private record Control(Component label, Component tooltip, boolean enabled, ActionButtonSpec spec, Runnable action) {}

    private void buttons(ActionBarEntry entry, UiRect column, int y, int height, int maximum) {
        var controls = new ArrayList<Control>();
        boolean confirms = false;
        if (entry != null && entry.interactive()) {
            boolean direct = entry.targetSpec().kind() == TargetInputKind.NONE || entry.targetSpec().kind() == TargetInputKind.ROLE;
            for (var spec : ActionButtonGroup.from(entry, interaction, true).buttons()) {
                if (spec.operation() == ActionButtonOperation.CONFIRM || spec.operation() == ActionButtonOperation.USE && (!direct || entry.visualState() == ActionBarVisualState.SELECTED)
                    || spec.operation() == ActionButtonOperation.CHARGE && entry.visualState() == ActionBarVisualState.SELECTED) continue;
                if (spec.operation() == ActionButtonOperation.USE) controls.add(new Control(Component.translatable(
                    entry.targetSpec().kind() == TargetInputKind.ROLE ? "gui.veiled.table.choose_role" : "gui.veiled.table.use"), spec.narration(), spec.enabled(), spec,
                    () -> { interaction.cancel(); activate(entry); }));
                else controls.add(new Control(shortLabel(entry, spec), spec.narration(),
                    spec.enabled() || (spec.operation() == ActionButtonOperation.PASS || spec.operation() == ActionButtonOperation.CHARGE)
                        && interaction.acceptsInput() && interaction.selectedCount() == 0, spec, () -> operate(entry, spec.operation())));
            }
            // The empty button keeps the row from moving once a choice exists.
            if (controls.isEmpty() && entry instanceof AbilityActionBarEntry ability && ability.ability().nightDecisionState() != NightDecisionState.NOT_APPLICABLE)
                controls.add(new Control(Component.translatable("gui.veiled.table.take_back"), Component.translatable("tooltip.veiled.action.clear"), false, null, () -> { }));
            for (var spec : ActionButtonGroup.from(entry, interaction, true).buttons()) if (spec.operation() == ActionButtonOperation.CONFIRM) {
                confirms = true;
                var verb = interaction.confirmsSinglePlayer() ? phrase("final_button", entry) : null;
                controls.add(new Control(verb == null ? spec.label() : verb, verb == null ? spec.narration() : verb, spec.enabled(), spec, () -> operate(entry, spec.operation())));
            }
        }
        var close = new Control(Component.translatable(confirms ? "gui.veiled.cancel" : "gui.veiled.table.close"),
            Component.translatable("tooltip.veiled.action.cancel"), !interaction.pendingSubmission(), null,
            () -> { interaction.cancel(); screen.rebuildTableWidgets(); });
        controls.add(confirms ? 0 : controls.size(), close);

        int width = Math.min(maximum, (column.width() - (controls.size() - 1) * GAP) / controls.size());
        int x = (column.left() + column.right() - controls.size() * width - (controls.size() - 1) * GAP) / 2;
        for (var control : controls) {
            var button = screen.addTableWidget(Button.builder(control.label(), ignored -> control.action().run()).bounds(x, y, width, height).build());
            button.active = control.enabled();
            if (!control.tooltip().equals(control.label())) button.setTooltip(Tooltip.create(control.tooltip()));
            if (control.spec() != null) {
                guidanceTopics.addAll(controlTopics(entry, control.spec()));
                if (control.spec().operation() == ActionButtonOperation.CONFIRM && control.enabled() && interaction.confirmsSinglePlayer())
                    finalButton = new UiRect(x - 1, y - 1, x + width + 1, y + height + 1);
            }
            x += width + GAP;
        }
    }

    /** Actions without a seat to click open first when they also offer something else, such as Skip. */
    private boolean opensFirst(ActionBarEntry entry) {
        var kind = entry.targetSpec().kind();
        return (kind == TargetInputKind.NONE || kind == TargetInputKind.ROLE) && ActionButtonGroup.from(entry, interaction, false).buttons().size() > 1;
    }

    // Their marker's family wording, such as "You protect", would be wrong for these.
    private static final java.util.Set<String> OWN_WORDING = java.util.Set.of("apprentice_choose", "ballot_thief_choose", "censor_choose", "collector_copy",
        "devourer_devour", "exorcist_choose", "forger_choose", "grave_robber_choose", "heretic_name_role", "hostage_kill", "hunter_guess", "misdirector_redirect",
        "nightwatchman_info", "pardoner_choose", "plaguebearer_infect", "potential_man_attempt", "professor_revive", "snake_charmer_choose",
        "suicide_bomber_detonate", "taster_choose", "turncoat_choose", "vigilant_guard");

    /** Wording for one ability, its family, or nothing. */
    private static Component phrase(String kind, ActionBarEntry entry, Object... arguments) {
        String id = entry instanceof AbilityActionBarEntry ability ? ability.ability().id()
            : entry instanceof PromptActionBarEntry prompt ? prompt.prompt().abilityId() : null;
        for (String suffix : new String[] {id, id != null && OWN_WORDING.contains(id) ? null : entry.presentationId()}) {
            String key = "gui.veiled." + kind + "." + suffix;
            if (suffix != null && net.minecraft.locale.Language.getInstance().has(key)) return Component.translatable(key, arguments);
        }
        return null;
    }

    /** What is true now: the saved choice, the final question, or what to choose. */
    private Component heading(ActionBarEntry entry) {
        var view = ClientGameState.view();
        if (entry == null || view == null) return question(entry);
        boolean saved = interaction.saved() && interaction.confirmedTarget().kind() != TargetInputKind.NONE;
        if (!saved && (!interaction.confirmsSinglePlayer() || interaction.selectedCount() == 0)) return question(entry);
        var target = saved ? chosen(view, interaction.confirmedTarget()) : draft(view);
        var phrase = saved && charges(interaction.confirmedTarget()) ? null : phrase(saved ? "saved" : "final", entry, target);
        return phrase != null ? phrase : Component.translatable(saved ? "gui.veiled.saved.default" : "gui.veiled.final.default", entry.name(), target);
    }

    /** Only a charging Po chooses nobody. */
    private static boolean charges(net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData target) {
        return target.kind() == TargetInputKind.PLAYER_LIST && target.players().isEmpty();
    }

    private static Component chosen(net.methanium.veiled.network.view.gameplay.PlayerGameView view, net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData target) {
        return target.kind() == TargetInputKind.NONE ? Component.translatable("gui.veiled.table.saved")
            : charges(target) ? Component.translatable("gui.veiled.charge") : LunaticDecisionText.target(view, target);
    }

    private Component draft(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        return Component.literal(String.join(", ", interaction.snapshot().orderedPlayers().stream().map(player -> {
            String name = ClientText.playerName(view, player), role = interaction.guessedRole(player);
            if (interaction.direction() != null) return Component.translatable("gui.veiled.lunatic_direction", name, Component.translatable(
                "gui.veiled.direction." + interaction.direction().name().toLowerCase(java.util.Locale.ROOT))).getString();
            return role == null ? name : Component.translatable("gui.veiled.lunatic_guess", name,
                Component.translatable("role.veiled." + role + ".name")).getString();
        }).toList()));
    }

    private record Status(Component text, int color) {}

    private List<Status> status(ActionBarEntry entry) {
        var view = ClientGameState.view();
        if (interaction.pendingSubmission() || interaction.snapshot().readOnly() || view == null) return List.of(new Status(choiceHint(entry), SOFT));
        if (interaction.saved()) return List.of(new Status(Component.translatable("gui.veiled.table.saved"), CHOSEN), new Status(Component.translatable(
            interaction.targetSpec().kind() == TargetInputKind.PLAYER ? "gui.veiled.table.change_seat" : "gui.veiled.table.changeable"), SOFT));
        if (interaction.selectedCount() == 0) return List.of(new Status(choiceHint(entry), AMBER));
        if (interaction.confirmsSinglePlayer()) return List.of(new Status(Component.translatable("gui.veiled.table.nothing_yet"), SOFT),
            new Status(Component.translatable("gui.veiled.table.confirm_final"), AMBER));
        return List.of(new Status(draft(view), AMBER), new Status(choiceHint(entry), SOFT));
    }

    private void buildCards(TableRows rows, net.methanium.veiled.network.view.gameplay.PlayerGameView view, List<ActionBarEntry> entries) {
        var active = entries.stream().filter(this::isActiveEntry).findFirst().orElse(null);
        boolean choosing = interaction.active();
        if (choosing) {
            title(heading(active), rows.row(rows.title(), 9), rows.title());
            var status = status(active);
            for (int i = 0; i < status.size(); i++) detail(rows, 2 + 13 * i, status.get(i).text(), status.get(i).color());
            buttons(active, rows.row(rows.foot(), TableRows.FOOT_HEIGHT), rows.foot(), TableRows.FOOT_HEIGHT, 60);
        } else if (picked != null) {
            title(picked.equals(view.selfId()) ? Component.translatable("gui.veiled.table.about_self")
                : Component.translatable("gui.veiled.table.about", ClientText.playerName(view, picked)), rows.row(rows.title(), 9), rows.title());
            boolean alive = view.players().stream().anyMatch(player -> player.id().equals(picked) && player.alive());
            detail(rows, 2, Component.translatable(alive ? "status.veiled.alive" : "status.veiled.dead"), SOFT);
            detail(rows, 15, Component.translatable("gui.veiled.table.about_hint"), SOFT);
        } else {
            long open = entries.stream().filter(entry -> entry.interactive() && (entry.visualState() == ActionBarVisualState.UNRESOLVED
                || entry.visualState() == ActionBarVisualState.BLOCKING_PROMPT)).count();
            boolean any = entries.stream().anyMatch(ActionBarEntry::interactive);
            var completed = completed();
            title(Component.translatable(any ? "gui.veiled.table.actions" : "gui.veiled.table.nothing"), rows.row(rows.title(), 9), rows.title());
            if (completed != null) detail(rows, 2, completed, CHOSEN);
            else if (open > 0) detail(rows, 2, ClientText.count((int) open, "gui.veiled.table.open"), AMBER);
            else if (allSaved(view, entries))
                detail(rows, 2, Component.translatable("gui.veiled.table.all_saved"), CHOSEN);
            if (entries.stream().anyMatch(entry -> entry.interactive() && entry.targetSpec().kind() != TargetInputKind.NONE)) detail(rows, details.isEmpty() ? 2 : 15, Component.translatable(open == 0 && entries.stream().anyMatch(entry -> entry.interactive() && entry.visualState() == ActionBarVisualState.SELECTED)
                ? "gui.veiled.table.pick_to_change" : entries.stream().anyMatch(TablePanel::takesPlayer) ? "gui.veiled.table.pick_card" : "gui.veiled.table.pick_skipped"), SOFT);
        }

        // A card keeps its place when it is saved, skipped or used up.
        var cards = new ArrayList<ActionBarEntry>();
        abilities(view).map(AbilityActionBarEntry::new)
            .filter(entry -> entry.ability().usesRemaining() == 0 || entries.contains(entry)).forEach(cards::add);
        entries.stream().filter(entry -> !(entry instanceof AbilityActionBarEntry)).forEach(cards::add);
        cards.sort(java.util.Comparator.comparing(entry -> !(entry instanceof PromptActionBarEntry)));
        var observed = observed(view);
        int total = cards.size() + observed.size(), pages = Math.max(1, Math.ceilDiv(total, TableRows.CARDS));
        if (followActiveAction && active != null) actionPage = cards.indexOf(active) / TableRows.CARDS;
        followActiveAction = false;
        actionPage = Math.clamp(actionPage, 0, pages - 1);
        int first = actionPage * TableRows.CARDS, shown = Math.min(TableRows.CARDS, total - first);
        // A short page stays centered.
        int shift = (TableRows.CARDS - shown) * (rows.cardWidth() + TableRows.CARD_GAP) / 2;
        for (int i = 0; i < shown; i++) {
            int index = first + i, left = rows.cardLeft(i) + shift;
            var bounds = new UiRect(left, rows.cards(), left + rows.cardWidth(), rows.cards() + rows.cardHeight());
            if (index < cards.size()) card(cards.get(index), bounds, view);
            else {
                var choice = observed.get(index - cards.size());
                var card = new ActionCard(bounds, new ActionButtonSpec(ActionButtonOperation.USE, Component.translatable(choice.actionNameKey()), false, null),
                    badge("lunatic_kill"), LunaticDecisionText.target(view, choice), SOFT, false, false, 0, ignored -> { });
                if (!choosing) card.details(LunaticDecisionText.summary(view, choice));
                screen.addTableWidget(card);
            }
        }
        if (picked != null) screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.table.close"), ignored -> pick(picked))
            .bounds(pages > 1 ? rows.center() - 62 : rows.center() - 30, rows.foot(), 60, TableRows.FOOT_HEIGHT).build());
        if (picked != null && pages > 1) pager(new UiRect(rows.center() + 2, rows.foot(), rows.center() + 78, rows.foot() + 16), rows.foot() - 1, actionPage, pages, next -> actionPage = next);
        else if (pages > 1 && !choosing) pager(rows.row(rows.foot(), TableRows.FOOT_HEIGHT), rows.foot() - 1, actionPage, pages, next -> actionPage = next);
    }

    // A choice can be open without being available, for example while the match is paused.
    private static boolean allSaved(net.methanium.veiled.network.view.gameplay.PlayerGameView view, List<ActionBarEntry> entries) {
        return view.phase() == net.methanium.veiled.game.session.state.MatchPhase.NIGHT_SELECTION
            && entries.stream().anyMatch(entry -> entry.visualState() == ActionBarVisualState.SELECTED || entry.visualState() == ActionBarVisualState.PASSED)
            && entries.stream().noneMatch(entry -> entry.visualState() == ActionBarVisualState.UNRESOLVED || entry.visualState() == ActionBarVisualState.BLOCKING_PROMPT);
    }

    private void card(ActionBarEntry entry, UiRect bounds, net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        boolean active = isActiveEntry(entry);
        var group = ActionButtonGroup.from(entry, interaction, active).buttons();
        final boolean enabled = !interaction.pendingSubmission() && (active || group.stream().anyMatch(ActionButtonSpec::enabled));
        var target = entry instanceof AbilityActionBarEntry ability ? ability.ability().selectedTarget()
            : entry instanceof PromptActionBarEntry prompt && prompt.prompt().progress() != null ? prompt.prompt().progress().acceptedTarget() : null;
        var chosen = target == null ? List.<java.util.UUID>of() : target.toDomain().explicitPlayers();
        boolean fullList = (entry.targetSpec().kind() == TargetInputKind.PLAYER_LIST || entry.targetSpec().kind() == TargetInputKind.GUESS_LIST)
            && chosen.size() >= entry.targetSpec().maximumPlayers();
        boolean picking = picked != null && takesPlayer(entry), possible = !picking
            || enabled && interaction.canChoose(entry.targetSpec(), entry instanceof NominationActionBarEntry, picked);
        boolean saved = !picking && entry.visualState() == ActionBarVisualState.SELECTED, drafting = active && interaction.snapshot().draft();
        Component status;
        int color = SOFT;
        List<java.util.UUID> players = List.of();
        if (picking) {
            status = possible ? pickStatus(entry, view, chosen, fullList) : Component.translatable("gui.veiled.card.pick.impossible");
            color = AMBER;
        } else if (drafting) {
            status = draft(view);
            color = AMBER;
            players = interaction.snapshot().orderedPlayers();
        } else if (saved) {
            status = target == null ? Component.translatable("gui.veiled.table.saved") : chosen(view, target);
            color = CHOSEN;
            players = chosen;
        } else if (entry.visualState() == ActionBarVisualState.PASSED) status = Component.translatable("gui.veiled.decision.passed");
        else if (!enabled) status = Component.translatable(entry instanceof AbilityActionBarEntry ability && ability.ability().usesRemaining() == 0
            ? "gui.veiled.card.used" : "gui.veiled.card.unavailable");
        else if (entry.visualState() != ActionBarVisualState.AVAILABLE) {
            status = Component.translatable("gui.veiled.card.choose." + (entry.targetSpec().kind() == TargetInputKind.ROLE ? "role"
                : entry.targetSpec().kind() == TargetInputKind.NONE ? "action" : "seat"));
            // Seconds until the choice skips itself.
            if (entry instanceof AbilityActionBarEntry ability && ability.ability().autoPassSecondsRemaining() > 0)
                status = Component.literal(ability.ability().autoPassSecondsRemaining() + " · ").append(status);
            color = AMBER;
        } else status = switch (entry) {
            case EarlyEndActionBarEntry ignored -> Component.translatable("gui.veiled.card.early_end");
            case NominationActionBarEntry nomination -> Component.translatable("gui.veiled.card.left", nomination.nomination().remainingNominations());
            case AbilityActionBarEntry ability when ability.ability().usesRemaining() > 0 -> Component.translatable("gui.veiled.card.left", ability.ability().usesRemaining());
            default -> Component.translatable("gui.veiled.card.ready");
        };

        var icon = switch (entry) {
            case AbilityActionBarEntry ability -> badge(net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.badgeIdForAbility(ability.ability().id()));
            case PromptActionBarEntry prompt when prompt.prompt().abilityId() != null ->
                badge(net.methanium.veiled.game.knowledge.presentation.ActionPresentationRegistry.badgeIdForAbility(prompt.prompt().abilityId()));
            case PromptActionBarEntry ignored -> badge("generic");
            case NominationActionBarEntry ignored -> net.methanium.veiled.Veiled.id("textures/gui/sprites/ui/actions/nominate.png");
            case EarlyEndActionBarEntry ignored -> net.methanium.veiled.Veiled.id("textures/gui/sprites/ui/actions/show_of_hands.png");
        };
        int face = players.size() == 1 ? 10 : 0;
        if (face > 0 && entry.targetSpec().kind() == TargetInputKind.PLAYER_ROLE_GUESS) {
            String role = drafting ? interaction.guessedRole(players.getFirst()) : target == null ? null : target.roleId();
            if (role != null) status = Component.translatable("gui.veiled.card.guess", ClientText.playerName(view, players.getFirst()),
                Component.translatable("role.veiled." + role + ".name"));
        }
        var spec = new ActionButtonSpec(ActionButtonOperation.USE, entry instanceof EarlyEndActionBarEntry
            ? Component.translatable("gui.veiled.card.show_of_hands") : entry.name(), enabled && possible, null);
        var card = screen.addTableWidget(new ActionCard(bounds, spec, icon, status, color, active, saved && !drafting, face, ignored -> {
            if (picking) choose(entry); else open(entry, active);
        }));
        // While choosing, a tooltip would cover the seats.
        if (!interaction.active()) card.details(entry.visualState() == ActionBarVisualState.PASSED && enabled ? actionTooltip(entry).copy().append("\n")
            .append(Component.translatable("gui.veiled.card.skipped_help").withStyle(net.minecraft.ChatFormatting.YELLOW)) : actionTooltip(entry));
        if (face > 0) faces.add(new CardFace(players.getFirst(), card.statusLeft(screen.tableFont()), bounds.top() + ActionCard.statusTop(bounds.height())));

        for (var option : group) guidanceTopics.addAll(controlTopics(entry, option));
        visibleAbility |= entry instanceof AbilityActionBarEntry && entry.interactive();
        visiblePrompt |= entry instanceof PromptActionBarEntry && entry.interactive();
        var limited = limitedHandle(entry, spec);
        if (limited != null) limitedTooltips.add(new LimitedTooltip(card, limited));
        actionBarSlots.add(new ActionBarSlot(entry, bounds));
    }

    /** What a click on this card would do with the picked player. */
    private Component pickStatus(ActionBarEntry entry, net.methanium.veiled.network.view.gameplay.PlayerGameView view, List<java.util.UUID> chosen, boolean fullList) {
        var kind = entry.targetSpec().kind();
        boolean guess = kind == TargetInputKind.PLAYER_ROLE_GUESS || kind == TargetInputKind.GUESS_LIST;
        boolean replaces = chosen.size() == 1 && entry.targetSpec().maximumPlayers() == 1;
        if (fullList) return Component.translatable("gui.veiled.card.pick.restart", ClientText.playerName(view, picked));
        if (chosen.contains(picked)) return Component.translatable("gui.veiled.card.pick.keep", ClientText.playerName(view, picked));
        return Component.translatable("gui.veiled.card.pick." + (replaces ? "replace" : guess ? "guess" : "choose"),
            ClientText.playerName(view, replaces ? chosen.getFirst() : picked));
    }

    private void choose(ActionBarEntry entry) {
        var player = picked;
        if (player == null || interaction.pendingSubmission()) return;
        begin(entry);
        interaction.choose(player);
        screen.rebuildTableWidgets();
    }

    private static net.minecraft.resources.Identifier badge(String id) {
        return net.methanium.veiled.Veiled.id("textures/gui/sprites/ui/badges/" + id + ".png");
    }

    private void open(ActionBarEntry entry, boolean active) {
        if (interaction.pendingSubmission()) return;
        if (active) {
            interaction.cancel();
            screen.rebuildTableWidgets();
            return;
        }
        if (entry.visualState() == ActionBarVisualState.PASSED) { operate(entry, ActionButtonOperation.PASS); return; }
        boolean usable = ActionButtonGroup.from(entry, interaction, false).buttons().getFirst().enabled();
        if (usable && !opensFirst(entry)) { operate(entry, ActionButtonOperation.USE); return; }
        // Charged and seatless actions open without acting, so their buttons can be read first.
        begin(entry);
        screen.rebuildTableWidgets();
    }

    private void detail(TableRows rows, int offset, Component text, int color) {
        details.add(new Line(text, rows.row(rows.lines() + offset, 9), rows.lines() + offset, color, false, true));
    }

    private static Component question(ActionBarEntry entry) {
        if (entry == null) return Component.translatable("gui.veiled.nominate");
        var question = entry.interactive() ? phrase("question", entry) : null;
        return question == null ? entry.name() : question;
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
            case PLAYER, PLAYER_ROLE_GUESS, PLAYER_DIRECTION -> Component.translatable(count == 0 ? "gui.veiled.table.click_seat"
                : interaction.confirmsSinglePlayer() ? "gui.veiled.table.confirm_final" : "gui.veiled.table.change_seat");
            case PLAYER_LIST, GUESS_LIST -> interaction.automaticallySubmitsCompleteList() && count == spec.maximumPlayers()
                ? Component.translatable("gui.veiled.table.sending_soon")
                : Component.translatable("gui.veiled.table.click_seats", count, spec.maximumPlayers());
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
        var completed = completed();
        if (completed == null && allSaved(view, entries)) completed = Component.translatable("gui.veiled.table.all_saved");
        lines.add(new Line(completed == null ? Component.translatable("gui.veiled.table.actions") : completed, column, top,
            completed == null ? CREAM : CHOSEN, true, true));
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
            case CLEAR -> Component.translatable("gui.veiled.table.take_back");
            case PASS -> {
                if (entry.visualState() == ActionBarVisualState.PASSED) yield Component.translatable("gui.veiled.table.take_back");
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

    private void buildDirections(UiRect area, TableRows rows) {
        boolean cards = rows != null;
        var column = cards ? rows.row(rows.cards(), rows.cardHeight()) : column(area, 150);
        int top = cards ? rows.title() : area.top() + Math.max(0, (area.height() - TITLE_HEIGHT - 3 * ROW_HEIGHT) / 2);
        title(Component.translatable("gui.veiled.select_direction"), cards ? rows.row(top, 9) : column, top);
        int x = cards ? rows.center() - 102 : column.left(), y = cards ? rows.cards() + 10 : top + TITLE_HEIGHT, width = cards ? 100 : column.width();
        for (var direction : net.methanium.veiled.game.mechanics.ability.target.SeatDirection.values()) {
            String id = direction.name().toLowerCase(java.util.Locale.ROOT);
            var button = screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.direction." + id), ignored -> {
                interaction.chooseDirection(direction); screen.rebuildTableWidgets();
            }).bounds(x, y, width, 20).build());
            button.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.direction." + id)));
            if (cards) x += width + GAP; else y += ROW_HEIGHT;
        }
        screen.addTableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> { interaction.cancel(); screen.rebuildTableWidgets(); })
            .bounds(cards ? rows.center() - 30 : x, cards ? rows.foot() : y, cards ? 60 : width, cards ? TableRows.FOOT_HEIGHT : 20).build());
    }

    void resetRoles() { rolePage = 0; roleSearch = ""; }

    private void buildRoles(UiRect area, TableRows table, net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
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

        boolean cards = table != null;
        var column = cards ? new UiRect(table.cardLeft(0), table.title(), table.cardLeft(TableRows.CARDS - 1) + table.cardWidth(), table.foot()) : column(area, 230);
        int columns = cards ? TableRows.CARDS : column.width() >= 200 ? 2 : 1;
        int cellWidth = cards ? table.cardWidth() : column.width() / columns, pitch = cards ? cellWidth + TableRows.CARD_GAP : cellWidth;
        int rowHeight = cards ? ROLE_HEIGHT + 1 : ROLE_HEIGHT;
        java.util.UUID player = interaction.rolePlayer();
        title(player == null ? Component.translatable("gui.veiled.select_role")
            : Component.translatable("gui.veiled.table.which_role", ClientText.playerName(view, player)), cards ? table.row(table.title(), 9) : column, column.top());

        int searchWidth = cards ? 120 : column.width();
        var search = new net.minecraft.client.gui.components.EditBox(screen.tableFont(), (column.left() + column.right() - searchWidth) / 2,
            column.top() + 11, searchWidth, cards ? 14 : 16, Component.translatable("gui.veiled.role_search"));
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

        int top = column.top() + (cards ? 27 : 31), footer = cards ? table.foot() : area.bottom() - 16;
        int rows = Math.max(1, (footer - 1 - top) / rowHeight), shown = rows * columns;
        var cells = roleCells(roles, rows, shown);
        rolePages = Math.max(1, Math.ceilDiv(cells.size(), shown));
        rolePage = Math.clamp(rolePage, 0, rolePages - 1);
        String selected = player == null ? null : interaction.guessedRole(player);
        var target = interaction.confirmedTarget();
        String saved = player == null || target == null ? null : target.players().equals(List.of(player)) ? target.roleId()
            : target.guesses().stream().filter(guess -> guess.player().equals(player)).map(guess -> guess.roleId()).findFirst().orElse(null);
        for (int cell = 0; cell < shown && rolePage * shown + cell < cells.size(); cell++) {
            var content = cells.get(rolePage * shown + cell);
            int left = column.left() + cell / rows * pitch, y = top + cell % rows * rowHeight;
            if (content.heading() != null) lines.add(new Line(Component.translatable("lobby.veiled.roles." + content.heading().toLowerCase(java.util.Locale.ROOT)),
                new UiRect(left + 2, y, left + 2 + screen.tableFont().width(Component.translatable("lobby.veiled.roles." + content.heading().toLowerCase(java.util.Locale.ROOT))), y + rowHeight),
                y + 2, color(content.heading()), false, true));
            var role = content.role();
            if (role == null) continue;
            var button = screen.addTableWidget(new RoleRow(new UiRect(left, y, left + cellWidth, y + ROLE_HEIGHT), Component.translatable(role.name()),
                role.id().equals(selected), role.id().equals(saved), color(VeiledRoleText.displayArchetype(role)),
                ignored -> { interaction.chooseRole(role.id()); screen.rebuildTableWidgets(); }));
            button.setTooltip(Tooltip.create(VeiledRoleText.roleName(role).copy().append("\n").append(VeiledRoleText.archetype(role))
                .append(" · ").append(VeiledRoleText.team(role)).append("\n")
                .append(net.methanium.veiled.client.screen.book.reference.RoleBookText.summary(role.ability()).copy().withStyle(net.minecraft.ChatFormatting.WHITE))));
        }

        boolean removable = player != null && interaction.hasGuess(player) && interaction.targetSpec().kind() == TargetInputKind.GUESS_LIST;
        screen.addTableWidget(Button.builder(Component.translatable(removable ? "gui.veiled.table.remove" : "gui.veiled.back"), ignored -> {
            if (removable) interaction.removeGuess(player); else interaction.cancelPicker();
            screen.rebuildTableWidgets();
        }).bounds(cards ? table.center() - 62 : column.left(), footer, cards ? 60 : 50, cards ? TableRows.FOOT_HEIGHT : 16).build());
        if (rolePages > 1) pager(cards ? new UiRect(table.center() + 2, footer, table.center() + 78, footer + 16) : new UiRect(column.left() + 54, footer, column.right(), area.bottom()),
            cards ? footer - 1 : footer, rolePage, rolePages, next -> rolePage = next);
    }

    private record RoleCell(String heading, net.methanium.veiled.network.view.gameplay.publicview.RolePublicView role) {}

    /** Roles under a heading per kind, which also explains the color beside each name. */
    private static List<RoleCell> roleCells(List<net.methanium.veiled.network.view.gameplay.publicview.RolePublicView> roles, int rows, int page) {
        var cells = new ArrayList<RoleCell>();
        for (var archetype : net.methanium.veiled.game.content.role.definition.RoleArchetype.values()) {
            boolean first = true;
            for (var role : roles) {
                if (!VeiledRoleText.displayArchetype(role).equals(archetype.name())) continue;
                // No heading at the foot of a column, and one again at the top of each page.
                if (first && rows > 1 && cells.size() % rows == rows - 1) cells.add(new RoleCell(null, null));
                if (first || cells.size() % page == 0) cells.add(new RoleCell(archetype.name(), null));
                cells.add(new RoleCell(null, role));
                first = false;
            }
        }
        return cells;
    }
    private static int color(String archetype) {
        return 0xFF000000 | net.minecraft.network.chat.TextColor.fromLegacyFormat(VeiledRoleText.archetypeColor(archetype)).getValue();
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
        for (var choice : observed(view)) {
            var summary = LunaticDecisionText.summary(view, choice);
            controls.add(new VeiledActionSelectorScreen.Control(summary, summary, false, () -> {}));
        }
        return controls;
    }

    private Component buttonTooltip(ActionBarEntry entry, ActionButtonSpec spec) {
        if (spec.operation() == ActionButtonOperation.CLEAR) return Component.translatable("tooltip.veiled.action.clear");
        return spec.operation() == ActionButtonOperation.USE ? actionTooltip(entry) : spec.narration().copy().append("\n").append(actionTooltip(entry));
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

    private static java.util.stream.Stream<AbilityView> abilities(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        return view.abilities().stream().filter(AbilityView::manual).filter(ability -> !ClientNightInput.over(view, ability));
    }

    /** Choices a Lunatic's target sees, which also belong to the night only. */
    private static List<net.methanium.veiled.network.view.gameplay.participant.LunaticDecisionView> observed(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        return switch (view.phase()) {
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> view.roleState().observedLunaticDecisions();
            case STARTING, MORNING, FREE_DAY, MEETING, RETURN_HOME, GAME_END -> List.of();
        };
    }

    private List<ActionBarEntry> actionBarEntries(net.methanium.veiled.network.view.gameplay.PlayerGameView view) {
        List<ActionBarEntry> result = new ArrayList<>();
        abilities(view)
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
        var state = ActionStateText.label(entry.visualState()).copy();
        if (entry instanceof AbilityActionBarEntry ability && ability.ability().selectedTarget() != null && ClientGameState.view() != null)
            state.append(": ").append(chosen(ClientGameState.view(), ability.ability().selectedTarget()));
        if (entry.visualState() != ActionBarVisualState.AVAILABLE) text.append("\n").append(state.withStyle(net.minecraft.ChatFormatting.GRAY));
        switch (entry) {
            case AbilityActionBarEntry abilityEntry -> {
                AbilityView ability = abilityEntry.ability();
                text.append(Component.literal("\n"));
                text.append(ClientText.count(ability.usesRemaining(), "gui.veiled.uses_remaining")
                    .withStyle(net.minecraft.ChatFormatting.GRAY));
                text.append(Component.literal("\n"));
                boolean required = ability.choiceRequirement() == net.methanium.veiled.game.mechanics.ability.policy.ChoiceRequirement.REQUIRED;
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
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
                text.append(Component.literal("\n"));
                text.append(Component.translatable(required ? "gui.veiled.required" : "gui.veiled.optional")
                    .withStyle(required ? net.minecraft.ChatFormatting.YELLOW : net.minecraft.ChatFormatting.GRAY));
            }
            case NominationActionBarEntry nomination -> {
                text.append(Component.literal("\n"));
                text.append(ClientText.count(nomination.nomination().remainingNominations(), "gui.veiled.nominations_remaining").withStyle(net.minecraft.ChatFormatting.GRAY));
            }
            case EarlyEndActionBarEntry ignored -> { }
        }
        return text;
    }

    /** Draws text on the table and returns true when the notes still need a tooltip. */
    boolean render(GuiGraphicsExtractor graphics, int mouseX, int mouseY, PlayerDiagramRenderer diagram, PlayerDiagramRenderer.Notes notes) {
        var font = screen.tableFont();
        var rows = screen.tableLayout().rows();
        for (var line : lines) line.extract(graphics, font);
        if (finalButton != null) graphics.outline(finalButton.left(), finalButton.top(), finalButton.width(), finalButton.height(), AMBER);
        renderExposure(graphics, mouseX, mouseY);
        if (rows == null) return notes != null;

        var view = ClientGameState.view();
        if (screen.showsMeeting()) {
            MeetingPanel.extract(graphics, screen.tableMinecraft(), rows, view, diagram);
            return notes != null;
        }
        for (var face : faces) {
            boolean alive = view == null || view.players().stream().noneMatch(player -> player.id().equals(face.player()) && !player.alive());
            diagram.extractFace(graphics, screen.tableMinecraft(), face.player(), alive, face.x(), face.y(), 8);
        }
        if (interaction.rolePickerOpen() || interaction.directionPickerOpen()) return false;
        if (notes == null) {
            for (var line : details) line.extract(graphics, font);
            return false;
        }
        return renderNotes(graphics, diagram, notes, rows);
    }

    /** Two lines: who it is and what a click does, and what is true about them now. The rim shows the neighbours. */
    private boolean renderNotes(GuiGraphicsExtractor graphics, PlayerDiagramRenderer diagram, PlayerDiagramRenderer.Notes notes, TableRows rows) {
        var font = screen.tableFont();
        var hint = hint(notes);
        var suffix = Component.literal(": ").append(hint != null ? hint : Component.translatable(notes.alive() ? "status.veiled.alive" : "status.veiled.dead"));
        int y = rows.lines(), width = rows.row(y, 9).width() - 11;
        if (font.width(notes.name()) + font.width(suffix) > width && hint != null) suffix = Component.empty();
        String name = font.plainSubstrByWidth(notes.name().getString(), width - font.width(suffix));
        int x = rows.center() - (font.width(name) + font.width(suffix) + 11) / 2;
        diagram.extractFace(graphics, screen.tableMinecraft(), notes.player(), notes.alive(), x, y, 8);
        graphics.text(font, name, x + 11, y, notes.selected() && !interaction.snapshot().draft() ? CHOSEN : CREAM, true);
        graphics.text(font, suffix, x + 11 + font.width(name), y, hint != null ? AMBER : SOFT, true);

        var facts = notes.reason() != null ? List.of(notes.reason()) : notes.details();
        if (facts.isEmpty()) return false;
        var fact = facts.getFirst();
        var row = rows.row(y + 14, 9);
        boolean fits = facts.size() == 1 && font.width(fact) <= row.width();
        new Line(fits ? fact : Component.translatable("gui.veiled.table.several_facts"), row, y + 14, notes.reason() != null ? SOFT : CREAM, false, true).extract(graphics, font);
        return !fits || notes.reason() != null && !notes.details().isEmpty();
    }

    private Component hint(PlayerDiagramRenderer.Notes notes) {
        if (!notes.selectable()) return null;
        var kind = interaction.targetSpec().kind();
        boolean list = kind == TargetInputKind.PLAYER_LIST || kind == TargetInputKind.GUESS_LIST;
        if (list && notes.selected()) return Component.translatable("gui.veiled.table.click_remove");
        if (list && interaction.selectedCount() >= interaction.targetSpec().maximumPlayers()) return null;
        if (kind == TargetInputKind.PLAYER_ROLE_GUESS || kind == TargetInputKind.GUESS_LIST) return Component.translatable("gui.veiled.table.click_role");
        if (notes.selected()) return null;
        if (kind == TargetInputKind.PLAYER_LIST || interaction.selectedCount() == 0) return Component.translatable("gui.veiled.table.click_choose");
        var view = ClientGameState.view();
        var active = view == null ? null : actionBarEntries(view).stream().filter(this::isActiveEntry).findFirst().orElse(null);
        var instead = active == null ? null : phrase("instead", active);
        return instead != null ? instead : Component.translatable("gui.veiled.instead.default");
    }

    /** Names the choice that was just accepted, such as "Slayer's shot: Osric". */
    private Component completed() {
        var view = ClientGameState.view();
        var completed = interaction.completed();
        return completed == null || view == null ? null : Component.translatable(completed.actionName()).append(": ")
            .append(chosen(view, completed.target()));
    }

    private void title(Component text, UiRect column, int y) { lines.add(new Line(text, column, y, CREAM, true, true)); }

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
        private final boolean selected, saved;
        private final int color;

        RoleRow(UiRect bounds, Component role, boolean selected, boolean saved, int color, OnPress press) {
            super(bounds.left(), bounds.top(), bounds.width(), bounds.height(), role, press, narration -> narration.get());
            this.selected = selected;
            this.saved = saved;
            this.color = color;
        }

        @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
            boolean pointed = isHoveredOrFocused();
            graphics.fill(getX(), getY(), getRight(), getBottom(), pointed ? CREAM : 0xFF0C0703);
            graphics.fill(getX() + 1, getY() + 1, getRight() - 1, getBottom() - 1, pointed ? 0xFF573A1E : 0xFF402814);
            graphics.fill(getX() + 1, getY() + 1, getX() + 4, getBottom() - 1, color);
            var font = net.minecraft.client.Minecraft.getInstance().font;
            var tag = Component.translatable("gui.veiled.table.saved_tag");
            int right = getRight() - 3;
            if (saved && font.width(getMessage()) + font.width(tag) + 14 <= getWidth()) {
                right -= font.width(tag);
                graphics.text(font, tag, right, getY() + 2, CHOSEN, true);
                right -= 3;
            }
            graphics.text(font, ActionCard.fit(font, getMessage(), right - getX() - 7), getX() + 7, getY() + 2,
                saved ? CHOSEN : selected ? AMBER : CREAM, true);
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
        // Cards say in words what is still open.
        if (screen.tableLayout().rows() == null && screen.tableMinecraft().level != null) for (var slot : actionBarSlots) {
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
