package net.methanium.veiled.client.screen;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.client.ClientSetupSnapshotState;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.methanium.veiled.network.view.MatchSetupIssueView;
import net.methanium.veiled.network.view.MatchSetupMapView;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.server.JoinState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

public final class MatchSetupScreen extends Screen implements MatchSetupViewConsumer, MatchSetupOwnedScreen {
    private static final int SNAPSHOT_TIMEOUT_TICKS = 100;
    private static final int MAX_SNAPSHOT_ATTEMPTS = 3;
    private UUID pendingSnapshotRequest;
    private int snapshotWaitTicks;
    private int snapshotAttempts;
    private boolean snapshotLoaded;
    private Component snapshotError;
    private boolean awaitingSnapshot = true;
    private boolean starting;
    private boolean selectingMap, selectingPreset, managingParticipants;
    private boolean selectingMatchPreset;
    private String pendingMapId;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final List<Label> labels = new ArrayList<>();
    private record Label(Component text, int y, int color) {}
    private int contentHeight;
    private int y;
    private enum SetupSection { PARTICIPANTS, MAP, ROLES, SETTINGS }

    public MatchSetupScreen() { super(Component.translatable("screen.veiled.match_setup")); }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean keyPressed(KeyEvent event) {
        if (minecraft.options.keyInventory.matches(event)) { onClose(); return true; }
        return super.keyPressed(event);
    }
    @Override public void tick() {
        super.tick();
        if (!awaitingSnapshot) return;
        if (pendingSnapshotRequest == null) {
            requestSnapshot();
            return;
        }
        if (++snapshotWaitTicks < SNAPSHOT_TIMEOUT_TICKS) return;
        if (snapshotAttempts < MAX_SNAPSHOT_ATTEMPTS) requestSnapshot();
        else snapshotFailed(pendingSnapshotRequest, Component.translatable("error.veiled.setup.timeout"));
    }

    private void requestSnapshot() {
        pendingSnapshotRequest = UUID.randomUUID();
        snapshotWaitTicks = 0;
        snapshotAttempts++;
        ClientPlayNetworking.send(new RequestMatchSetupPayload(pendingSnapshotRequest));
    }

    public void snapshotReceived(UUID requestId, boolean changed) {
        boolean directResponse = requestId.equals(pendingSnapshotRequest);
        if (!directResponse && !requestId.equals(SetupSnapshotPayload.PUSH)) return;
        boolean wasWaiting = awaitingSnapshot;
        if (directResponse || awaitingSnapshot) {
            pendingSnapshotRequest = null;
            awaitingSnapshot = false;
            snapshotLoaded = true;
            snapshotError = null;
        }
        if (snapshotLoaded && (directResponse || changed || wasWaiting)) refreshFromMatchSetup();
    }

    public void snapshotFailed(UUID requestId, Component error) {
        if (!requestId.equals(pendingSnapshotRequest)) return;
        pendingSnapshotRequest = null;
        awaitingSnapshot = false;
        snapshotLoaded = false;
        snapshotError = error;
        refreshFromMatchSetup();
    }

    private net.methanium.veiled.network.view.MatchSetupView setupView() {
        var snapshot = ClientSetupSnapshotState.current();
        return snapshot == null ? null : snapshot.matchSetup();
    }
    public void startRejected() { starting = false; refreshFromMatchSetup(); }
    @Override public void refreshFromMatchSetup() { clearWidgets(); init(); }
    private int bottom() { return height - 92; }

    @Override protected void init() {
        labels.clear();
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width), footer = SetupLayout.footerY(height);
        var view = setupView();
        Button start = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.match_setup.start"), ignored -> {
            var current = setupView();
            if (!snapshotLoaded || awaitingSnapshot || starting || current == null || !current.ready()) return;
            starting = true; refreshFromMatchSetup();
            ClientPlayNetworking.send(new StartMatchPayload(ClientSetupSnapshotState.current().revision()));
        }).bounds(x, footer, (w - 6) * 2 / 3, 20).build());
        start.active = snapshotLoaded && !awaitingSnapshot && !starting && view != null && view.ready();
        addRenderableWidget(Button.builder(Component.translatable("gui.close"), ignored -> onClose())
            .bounds(x + (w - 6) * 2 / 3 + 6, footer, w - (w - 6) * 2 / 3 - 6, 20).build());
        if (snapshotError != null) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> {
            snapshotError = null;
            snapshotAttempts = 0;
            snapshotWaitTicks = 0;
            pendingSnapshotRequest = null;
            awaitingSnapshot = true;
            snapshotLoaded = false;
            refreshFromMatchSetup();
        }).bounds(x, Math.min(footer - 26, 46 + font.split(snapshotError, w).size() * (font.lineHeight + 2)), w, 20).build());
        if (!snapshotLoaded || view == null || awaitingSnapshot) return;
        y = 30 - scroll.offset();
        sectionHeader(SetupSection.PARTICIPANTS);
        label(Component.translatable("screen.veiled.setup.players_summary", view.roster().playerCount(),
            view.participants().stream().filter(player -> player.online()).count()), 0xFFFFFFFF);
        action(Component.translatable("screen.veiled.setup.manage_participants"), () -> {
            managingParticipants = !managingParticipants; refreshFromMatchSetup();
        });
        if (managingParticipants) for (var player : view.participants()) {
            var state = Component.translatable("screen.veiled.setup.participant." + player.state().name().toLowerCase(java.util.Locale.ROOT));
            var name = Component.literal(player.name()).append(" · ").append(state);
            if (!player.online()) name.append(" · ").append(Component.translatable("screen.veiled.setup.offline"));
            label(name, 0xFFFFFFFF);
            int choiceWidth = (w - 8) / 3;
            for (var choice : JoinState.values()) {
                var button = addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.participant."
                        + choice.name().toLowerCase(java.util.Locale.ROOT)), ignored -> ClientPlayNetworking.send(
                            new SetLobbyParticipantStatePayload(player.playerId(), choice)))
                    .bounds(x + choice.ordinal() * (choiceWidth + 4), y, choiceWidth, 20).build());
                button.active = player.state() != choice;
                button.visible = y >= 30 && y + 20 <= bottom();
                button.setTooltip(Tooltip.create(Component.translatable("screen.veiled.setup.participant."
                    + choice.name().toLowerCase(java.util.Locale.ROOT) + ".help")));
            }
            y += 26;
        }
        y += 8;
        sectionHeader(SetupSection.MAP);
        var map = view.selectedMap();
        label(map == null ? Component.translatable("command.veiled.none") : Component.literal(map.displayName())
            .append(" · ").append(Component.translatable("screen.veiled.setup.map_capacity", map.playerSlots())), 0xFFFFFFFF);
        action(Component.translatable("screen.veiled.setup.choose_map"), () -> {
            selectingMap = !selectingMap; pendingMapId = view.selectedMapId(); refreshFromMatchSetup();
        });
        if (selectingMap) {
            for (var option : view.maps()) {
                Button choice = action(Component.literal(option.id().equals(pendingMapId) ? "> " : "")
                    .append(option.displayName()).append(" · ").append(Component.translatable("screen.veiled.setup.map_capacity", option.playerSlots()))
                    .append(" · ").append(Component.translatable(option.compatible()
                        ? "screen.veiled.map_selection.compatible" : "screen.veiled.map_selection.incompatible")), () -> {
                        pendingMapId = option.id(); refreshFromMatchSetup();
                    });
                Component tooltip = Component.translatable(option.compatible()
                    ? "screen.veiled.map_selection.compatible" : "screen.veiled.map_selection.incompatible");
                for (var issue : option.issues()) tooltip = tooltip.copy().append("\n").append(MatchSetupIssueText.message(issue));
                choice.setTooltip(Tooltip.create(tooltip));
            }
            Button choose = action(Component.translatable("screen.veiled.setup.select_map"), () -> chooseMap(pendingMapId));
            choose.active = pendingMapId != null;
        }
        y += 8;
        sectionHeader(SetupSection.ROLES);
        String preset = view.roster().sourcePresetId();
        label(preset == null ? Component.translatable("screen.veiled.roster_setup.custom") : presetName(preset), 0xFFFFFFFF);
        action(Component.translatable("screen.veiled.setup.choose_preset"), () -> {
            selectingPreset = !selectingPreset; refreshFromMatchSetup();
        });
        var roster = ClientSetupSnapshotState.current().rosterSetup();
        if (preset != null && roster.presets().stream().anyMatch(option -> option.id().equals(preset)
                && !option.supportsCurrentPlayerCount()))
            label(Component.translatable("error.veiled.roster.preset_player_count_unsupported", preset, roster.playerCount()), 0xFFFF5555);
        if (selectingPreset && roster != null) for (var option : roster.presets()) {
            Button choice = action(presetName(option.id()), () -> ClientPlayNetworking.send(new ApplyRosterPresetPayload(option.id())));
            choice.active = option.supportsCurrentPlayerCount();
            choice.setTooltip(Tooltip.create(Component.translatable("preset.veiled." + option.id() + ".description")
                .append("\n").append(Component.translatable("screen.veiled.setup.preset_counts",
                    option.supportedPlayerCounts().stream().map(String::valueOf).collect(java.util.stream.Collectors.joining(", "))))));
        }
        y += 8;
        var counts = view.roster();
        label(Component.translatable("screen.veiled.match_setup.roster_summary", counts.villagers(), counts.burdeners(),
            counts.accomplices(), counts.instigators(), counts.neutrals(), counts.possibleRoleCount()), 0xFFAAAAAA);
        action(Component.translatable("screen.veiled.setup.edit_roles"), () -> minecraft.gui.setScreen(new RosterSetupScreen(this)));
        y += 8;
        sectionHeader(SetupSection.SETTINGS);
        action(Component.translatable("screen.veiled.setup.match_preset"), () -> {
            selectingMatchPreset = !selectingMatchPreset;
            refreshFromMatchSetup();
        });
        if (selectingMatchPreset) {
            label(Component.translatable("screen.veiled.setup.match_preset_help"), 0xFFAAAAAA);
            if (ClientSetupSnapshotState.current().matchPresetLoadFailed())
                label(Component.translatable("screen.veiled.setup.match_presets_unavailable"), 0xFFFF6666);
            if (ClientSetupSnapshotState.current().matchPresets().isEmpty())
                label(Component.translatable("screen.veiled.setup.no_match_presets"), 0xFFAAAAAA);
            for (var option : ClientSetupSnapshotState.current().matchPresets()) {
                var choice = action(Component.literal(option.id()), () -> ClientPlayNetworking.send(new ApplyMatchPresetPayload(option.id())));
                choice.active = option.applicable();
                Component tooltip = Component.translatable("screen.veiled.setup.match_preset_details", option.rosterPresetId(),
                    option.mapId() == null ? Component.translatable("screen.veiled.setup.preserve_map") : Component.literal(option.mapId()));
                for (var change : option.changes()) {
                    tooltip = tooltip.copy().append("\n").append(Component.translatable("setting.veiled." + change.settingId()))
                        .append(": ").append(change.currentValue()).append(" → ").append(change.proposedValue());
                }
                if (!option.applicable()) tooltip = tooltip.copy().append("\n")
                    .append(Component.translatable(option.errorKey()));
                choice.setTooltip(Tooltip.create(tooltip));
            }
        }
        label(Component.translatable("setting.veiled.locator_bar_mode").append(": ")
            .append(locatorLabel(view.locatorBarMode())), 0xFFFFFFFF);
        label(Component.translatable("screen.veiled.locator_bar.map_default", locatorLabel(view.defaultLocatorBarMode())), 0xFFAAAAAA);
        int locatorChoiceWidth = (w - 8) / 3;
        for (var mode : net.methanium.veiled.config.LocatorBarMode.values()) {
            var choice = addRenderableWidget(Button.builder(locatorLabel(mode), ignored -> ClientPlayNetworking.send(
                new ApplyGameSettingOverridesPayload(List.of(new ApplyGameSettingOverridesPayload.Change("locatorBarMode", false, mode.name())))))
                .bounds(x + mode.ordinal() * (locatorChoiceWidth + 4), y, locatorChoiceWidth, 20).build());
            choice.active = map != null && view.locatorBarMode() != mode;
            choice.visible = y >= 30 && y + 20 <= bottom();
            choice.setTooltip(Tooltip.create(Component.translatable("setting.veiled.locator_bar_mode.tooltip")));
        }
        y += 26;
        if (view.locatorBarOverridden()) action(Component.translatable("screen.veiled.locator_bar.reset"),
            () -> ClientPlayNetworking.send(new ApplyGameSettingOverridesPayload(List.of(
                new ApplyGameSettingOverridesPayload.Change("locatorBarMode", true, "")))));
        label(Component.translatable("screen.veiled.locator_bar.visibility"), 0xFFAAAAAA);
        label(Component.translatable(view.overrideCount() == 0 ? "screen.veiled.setup.using_defaults" : "screen.veiled.setup.custom_summary",
            view.overrideCount(), view.roleOverrideCount()), 0xFFAAAAAA);
        Button settings = action(Component.translatable("screen.veiled.setup.game_settings"),
            () -> minecraft.gui.setScreen(new SetupGameSettingsScreen(this)));
        settings.active = map != null;
        contentHeight = y + scroll.offset() - 30;
        int oldOffset = scroll.offset();
        scroll.clamp(contentHeight, Math.max(0, bottom() - 30));
        if (oldOffset != scroll.offset()) { clearWidgets(); init(); return; }
        var issue = firstIssue();
        if (issue != null) {
            if (SetupIssueNavigation.canOpen(issue)) addRenderableWidget(Button.builder(
                Component.translatable("screen.veiled.match_setup.fix"), ignored -> SetupIssueNavigation.open(this, issue))
                .bounds(x, height - 54, (w - 6) / 2, 20).build());
            addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.issues"),
                ignored -> minecraft.gui.setScreen(new SetupIssuesScreen(this)))
                .bounds(x + (w + 6) / 2, height - 54, (w - 6) / 2, 20).build());
        }
    }

    public void showMaps() {
        selectingMap = true;
        pendingMapId = setupView() == null ? null : setupView().selectedMapId();
        scroll.clamp(0, 0); refreshFromMatchSetup();
    }
    public void showParticipants() { managingParticipants = true; scroll.clamp(0, 0); refreshFromMatchSetup(); }
    public void showPresets() { selectingPreset = true; scroll.clamp(0, 0); refreshFromMatchSetup(); }
    private void chooseMap(String id) {
        var view = setupView();
        if (view == null || id == null) return;
        MatchSetupMapView chosen = view.maps().stream().filter(map -> map.id().equals(id)).findFirst().orElse(null);
        if (chosen == null) return;
        selectingMap = false;
        if (id.equals(view.selectedMapId())) { refreshFromMatchSetup(); return; }
        if (view.overrideCount() > 0) minecraft.gui.setScreen(new MapOverrideChoiceScreen(this, chosen));
        else { ClientPlayNetworking.send(new SelectMatchMapPayload(id, false)); refreshFromMatchSetup(); }
    }
    static Component presetName(String id) { return Component.translatable("preset.veiled." + id + ".name"); }
    private static Component locatorLabel(net.methanium.veiled.config.LocatorBarMode mode) {
        return Component.translatable("screen.veiled.locator_bar." + mode.name().toLowerCase(java.util.Locale.ROOT));
    }
    private void label(Component text, int color) {
        labels.add(new Label(text, y, color));
        y += font.split(text, SetupLayout.contentWidth(width)).size() * (font.lineHeight + 2) + 2;
    }
    private void sectionHeader(SetupSection section) {
        var destinations = switch (section) {
            case PARTICIPANTS -> List.of(net.methanium.veiled.network.view.SetupIssueDestination.PARTICIPANTS);
            case MAP -> List.of(net.methanium.veiled.network.view.SetupIssueDestination.MAP_SELECTION,
                net.methanium.veiled.network.view.SetupIssueDestination.MAP_MAINTENANCE);
            case ROLES -> List.of(net.methanium.veiled.network.view.SetupIssueDestination.ROLES,
                net.methanium.veiled.network.view.SetupIssueDestination.PRESET_SELECTION);
            case SETTINGS -> List.of(net.methanium.veiled.network.view.SetupIssueDestination.GAME_SETTING);
        };
        var issues = setupView().issues().stream().filter(issue -> destinations.contains(issue.destination())).toList();
        label(Component.translatable("screen.veiled.setup.section_title." + section.name().toLowerCase(java.util.Locale.ROOT))
            .withStyle(net.minecraft.ChatFormatting.GOLD), 0xFFFFFFFF);
        if (!issues.isEmpty()) label(Component.translatable("screen.veiled.setup.issue_summary",
            issues.stream().filter(issue -> issue.severity() == IssueSeverity.ERROR).count(),
            issues.stream().filter(issue -> issue.severity() == IssueSeverity.WARNING).count()), 0xFFAAAAAA);
    }
    private Button action(Component text, Runnable action) {
        Button button = addRenderableWidget(Button.builder(text, ignored -> action.run())
            .bounds(SetupLayout.left(width), y, SetupLayout.contentWidth(width), 20).build());
        button.visible = y >= 30 && y + 20 <= bottom();
        y += 22;
        return button;
    }
    private MatchSetupIssueView firstIssue() {
        var view = setupView();
        return view == null ? null : view.issues().stream().sorted(java.util.Comparator.comparing(
            (MatchSetupIssueView issue) -> issue.severity() != IssueSeverity.ERROR)
            .thenComparing(issue -> !SetupIssueNavigation.canOpen(issue))).findFirst().orElse(null);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (y >= 30 && y < bottom() && scroll.scroll(vertical, contentHeight, Math.max(0, bottom() - 30))) {
            refreshFromMatchSetup(); return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        VeiledScreenText.title(graphics, font, title, width);
        int x = SetupLayout.left(width), w = SetupLayout.contentWidth(width);
        if (!snapshotLoaded || awaitingSnapshot || setupView() == null) {
            int lineY = 40;
            for (var line : font.split(snapshotError == null ? Component.translatable("screen.veiled.setup.loading") : snapshotError, w)) {
                graphics.text(font, line, x, lineY, snapshotError == null ? 0xFFAAAAAA : 0xFFFF5555, false);
                lineY += font.lineHeight + 2;
            }
            return;
        }
        if (bottom() > 30) {
            graphics.enableScissor(x, 30, x + w, bottom());
            for (var label : labels) {
                int lineY = label.y();
                for (var line : font.split(label.text(), w)) {
                    graphics.text(font, line, x, lineY, label.color(), false);
                    lineY += font.lineHeight + 2;
                }
                if (mouseX >= x && mouseX < x + w && mouseY >= Math.max(30, label.y())
                        && mouseY < Math.min(bottom(), label.y() + 12) && font.width(label.text()) > w)
                    graphics.setTooltipForNextFrame(font, label.text(), mouseX, mouseY);
            }
            graphics.disableScissor();
        }
        var view = setupView();
        boolean ready = view.ready();
        boolean warnings = view.issues().stream().anyMatch(issue -> issue.severity() == IssueSeverity.WARNING);
        String statusKey = !ready ? "screen.veiled.setup.cannot_start"
            : warnings ? "screen.veiled.setup.ready_with_warnings" : "screen.veiled.setup.configuration_ready";
        graphics.text(font, Component.translatable(statusKey), x, height - 88,
            !ready ? 0xFFFF5555 : warnings ? 0xFFFFFF55 : 0xFF55FF55, false);
        graphics.text(font, Component.translatable("screen.veiled.setup.issue_summary",
            view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.ERROR).count(),
            view.issues().stream().filter(issue -> issue.severity() == IssueSeverity.WARNING).count()), x, height - 76, 0xFFAAAAAA, false);
    }
}
