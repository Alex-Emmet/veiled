package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.config.model.LobbyStability;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.screen.VeiledSubScreen;
import net.methanium.veiled.client.screen.widgets.VerticalScrollState;
import net.methanium.veiled.client.session.UiDomain;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserRequest.Action;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult;
import net.methanium.veiled.network.payload.setup.room.LobbyReleaseBrowserResult.Status;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView;
import net.methanium.veiled.network.view.setup.room.LobbyAdminView.SelectionAvailability;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Identity;
import net.methanium.veiled.network.view.setup.room.LobbyReleasePage.Row;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

public final class LobbyReleaseBrowserScreen extends VeiledSubScreen {
    private static final String KEY = "lobby.veiled.browser.";
    private static final int ROW_HEIGHT = 24;
    private final UUID roomEpoch;
    private final VerticalScrollState scroll = new VerticalScrollState();
    private final LinkedHashMap<Object, AbstractWidget> controls = new LinkedHashMap<>();
    private LobbyReleasePage projection;
    private Identity selected;
    private LobbyReleaseBrowserRequest pending;
    private int pendingTicks;
    private LobbyReleaseBrowserResult feedback;
    private LobbyReleaseBrowserResult inspection;
    private int page = 1;
    private boolean selectionMissing;
    private int listHeight;
    private String stabilityInput;
    private boolean refreshOnOpen = true;
    private LobbyAdminView admin;
    private boolean waiting;

    LobbyReleaseBrowserScreen(LobbyStatusScreen parent, UUID roomEpoch) {
        super(parent, Component.translatable(KEY + "title"));
        this.roomEpoch = roomEpoch;
    }

    public static void register() {
        ClientPayloadDispatch.register(LobbyReleaseBrowserResult.TYPE, (result, context) -> {
            if (context.client().gui.screen() instanceof LobbyReleaseBrowserScreen browser) browser.receive(result);
        });
    }

    @Override protected void init() {
        var room = ClientRoomState.view();
        admin = room == null ? null : room.lobbyStatus().flatMap(status -> status.administration()).orElse(null);
        waiting = room != null && room.stage() == RoomStage.WAITING;
        if (room == null || !room.roomEpoch().equals(roomEpoch) || admin == null) return;
        if (refreshOnOpen) {
            refreshOnOpen = false;
            send(Action.PAGE, page, 0, Optional.empty());
        }
        if (stabilityInput == null) stabilityInput = Long.toString(admin.nextRestart().stabilityMillis());

        int contentWidth = Math.min(412, width - 16);
        int left = (width - contentWidth) / 2;
        int column = (contentWidth - 8) / 3;
        int footer = height - 96;
        listHeight = Math.max(ROW_HEIGHT, footer - 77);
        controls.clear();
        var row = selectedRow();
        if (projection != null) {
            scroll.clamp(projection.rows().size() * ROW_HEIGHT, listHeight);
            for (int index = 0; index < projection.rows().size(); index++) {
                int y = 71 + index * ROW_HEIGHT - scroll.offset();
                if (y < 71 || y + 20 > 71 + listHeight) continue;
                var entry = projection.rows().get(index);
                var id = entry.identity().orElse(null);
                var message = id == null
                    ? Component.translatable(KEY + "invalid_manifest", entry.incident().map(UUID::toString).orElse(""))
                    : Component.literal((id.equals(selected) ? "> " : "") + id.releaseId());
                var releaseButton = button(id == null ? index : id, message, left, y, contentWidth,
                    id != null && pending == null, () -> select(id));
                if (id != null) {
                    var tooltip = Component.literal(id.digest());
                    if (id.equals(selected) && inspection != null) {
                        inspection.checkedHost().ifPresent(host -> tooltip.append("\n").append(Component.translatable(KEY + "checked_host",
                            host.minecraftVersion(), host.adapter(), host.primaryStem(), host.minY(), (long) host.minY() + host.height() - 1)));
                    }
                    releaseButton.setTooltip(net.minecraft.client.gui.components.Tooltip.create(tooltip));
                } else {
                    entry.incident().ifPresent(incident -> releaseButton.setTooltip(
                        net.minecraft.client.gui.components.Tooltip.create(Component.literal(incident.toString()))));
                }
            }
        }

        boolean idle = pending == null;
        button("previous", text("previous"), left, 47, column, idle && page > 1, () -> turnPage(page - 1));
        button("next", text("next"), left + column + 4, 47, column,
            idle && projection != null && page < projection.pageCount(), () -> turnPage(page + 1));
        button(Action.REBUILD, text("rebuild"), left + 2 * (column + 4), 47, column, idle,
            () -> submit(Action.REBUILD, page, 0, Optional.empty()));

        boolean freshInventory = projection != null && projection.generation() == admin.inventoryGeneration();
        boolean selectionAvailable = switch (admin.nextRestart().availability()) {
            case AVAILABLE, OFFLINE_DECOMMISSION_REQUIRED -> true;
            case BUSY, RECONCILIATION_REQUIRED, UNREAD -> false;
        };
        button(Action.INSPECT, text("inspect"), left, footer, column, idle && freshInventory && row != null,
            () -> submit(Action.INSPECT, page, 0, Optional.empty()));
        button(Action.SELECT, text("select"), left + column + 4, footer, column,
            idle && waiting && selectionAvailable && freshInventory && row != null && row.canSelect(),
            () -> submit(Action.SELECT, page, 0, Optional.empty()));
        var retirement = projection == null ? Optional.<UUID>empty() : projection.unresolvedRetirement();
        if (retirement.isPresent()) {
            button(Action.RECONCILE_RETIREMENT, text("reconcile_retirement"), left + 2 * (column + 4), footer, column,
                idle && waiting && freshInventory, () -> submit(Action.RECONCILE_RETIREMENT, page, 0, retirement));
        } else {
            button(Action.RETIRE, text("retire"), left + 2 * (column + 4), footer, column,
                idle && waiting && freshInventory && row != null && row.canRetire(), () -> submit(Action.RETIRE, page, 0, Optional.empty()));
        }

        var restart = admin.nextRestart();
        int settingsY = footer + 24;
        boolean change = idle && waiting && selectionAvailable;
        boolean disable = change && restart.availability() == SelectionAvailability.AVAILABLE;
        if (restart.unresolvedOperation().isPresent()) {
            button(Action.RECONCILE_SELECTION, text("reconcile_selection"), left, settingsY, column * 2 + 4,
                idle && waiting && restart.availability() == SelectionAvailability.RECONCILIATION_REQUIRED,
                () -> submit(Action.RECONCILE_SELECTION, page, 0, restart.unresolvedOperation()));
        } else {
            button(Action.DISABLE, text("disable"), left, settingsY, column, disable && restart.enabled(),
                () -> submit(Action.DISABLE, page, 0, Optional.empty()));
            button(Action.CLEAR, text("clear"), left + column + 4, settingsY, column, disable && restart.target().isPresent(),
                () -> submit(Action.CLEAR, page, 0, Optional.empty()));
        }
        var stabilityButton = button(Action.STABILITY, text("stability"), left + 2 * (column + 4), settingsY, column,
            change && LobbyStability.valid(stabilityMillis()), this::updateStability);
        var millis = new EditBox(font, left + 2 * (column + 4), settingsY + 24, column, 20, text("stability"));
        millis.setMaxLength(6);
        millis.setValue(stabilityInput);
        millis.setResponder(value -> {
            stabilityInput = value;
            stabilityButton.active = change && LobbyStability.valid(stabilityMillis());
        });
        millis.active = change;
        controls.put("millis", addRenderableWidget(millis));
        button("back", Component.translatable("gui.veiled.back"), left, settingsY + 24, column, true, this::onClose);
    }

    private Button button(Object key, Component label, int x, int y, int width, boolean enabled, Runnable action) {
        var button = Button.builder(label, ignored -> action.run()).bounds(x, y, width, 20).build();
        button.active = enabled;
        controls.put(key, addRenderableWidget(button));
        return button;
    }

    private void rebuild() {
        var focused = controls.entrySet().stream().filter(entry -> entry.getValue() == getFocused())
            .map(java.util.Map.Entry::getKey).findFirst().orElse(null);
        rebuildWidgets();
        var replacement = controls.get(focused);
        if (replacement != null && replacement.active && replacement.visible) setFocused(replacement);
    }

    private void select(Identity identity) {
        if (!identity.equals(selected)) inspection = null;
        selected = identity;
        selectionMissing = false;
        rebuild();
    }

    private void turnPage(int next) {
        if (send(Action.PAGE, next, 0, Optional.empty())) rebuild();
    }

    private void updateStability() {
        long millis = stabilityMillis();
        if (LobbyStability.valid(millis)) submit(Action.STABILITY, page, millis, Optional.empty());
    }

    private long stabilityMillis() {
        try { return Long.parseLong(stabilityInput); }
        catch (NumberFormatException invalid) { return 0; }
    }

    private void submit(Action action, int requestedPage, long millis, Optional<UUID> operation) {
        if (send(action, requestedPage, millis, operation)) rebuild();
    }

    private boolean send(Action action, int requestedPage, long millis, Optional<UUID> operation) {
        if (pending != null || admin == null || !ClientPlayNetworking.canSend(LobbyReleaseBrowserRequest.TYPE)
                || action.requiresRelease() && selected == null) return false;
        long generation = projection == null ? admin.inventoryGeneration() : projection.generation();
        pending = new LobbyReleaseBrowserRequest(roomEpoch, UUID.randomUUID(), action, requestedPage, generation,
            admin.nextRestart().revision(), action.requiresRelease() ? Optional.of(selected) : Optional.empty(), millis, operation);
        pendingTicks = 0;
        ClientPlayNetworking.send(pending);
        return true;
    }

    private void receive(LobbyReleaseBrowserResult result) {
        if (pending == null || !roomEpoch.equals(result.roomEpoch()) || !pending.requestId().equals(result.requestId())) return;
        var completed = pending;
        pending = null;
        if (result.status() == Status.FORBIDDEN) {
            closeRevoked();
            return;
        }

        feedback = result;
        result.page().ifPresent(next -> {
            boolean navigated = completed.action() == Action.PAGE && completed.page() != page;
            if (next.page() != page) scroll.reset();
            if (navigated) {
                clearSelection();
            } else if (selected != null && next.rows().stream().noneMatch(row -> row.identity().filter(selected::equals).isPresent())) {
                int previousIndex = projection == null ? 0 : Math.max(0, projection.rows().indexOf(selectedRow()));
                selected = neighboringRelease(next, previousIndex);
                inspection = null;
                selectionMissing = true;
            }
            projection = next;
            page = next.page();
        });
        if (completed.action() == Action.INSPECT && completed.identity().filter(id -> id.equals(selected)).isPresent()
                && (result.status() == Status.VERIFIED_COMPATIBLE || result.status() == Status.VERIFIED_INCOMPATIBLE)) {
            inspection = result;
        }
        rebuild();
    }

    private static Identity neighboringRelease(LobbyReleasePage page, int priorIndex) {
        Identity best = null;
        int distance = Integer.MAX_VALUE;
        for (int i = 0; i < page.rows().size(); i++) {
            var candidate = page.rows().get(i).identity();
            if (candidate.isPresent() && Math.abs(i - priorIndex) < distance) {
                best = candidate.orElseThrow();
                distance = Math.abs(i - priorIndex);
            }
        }
        return best;
    }

    private Row selectedRow() {
        if (projection == null || selected == null) return null;
        return projection.rows().stream().filter(row -> row.identity().filter(selected::equals).isPresent()).findFirst().orElse(null);
    }

    @Override public void refreshFromView() {
        var room = ClientRoomState.view();
        var nextAdmin = room == null ? null : room.lobbyStatus().flatMap(status -> status.administration()).orElse(null);
        if (room == null || !roomEpoch.equals(room.roomEpoch()) || nextAdmin == null) {
            closeRevoked();
            return;
        }

        boolean nextWaiting = room.stage() == RoomStage.WAITING;
        if (Objects.equals(admin, nextAdmin) && waiting == nextWaiting) return;
        boolean refreshPage = admin != null && (admin.inventoryGeneration() != nextAdmin.inventoryGeneration()
            || !admin.nextRestart().equals(nextAdmin.nextRestart()) || waiting != nextWaiting);
        if (admin != null && Long.toString(admin.nextRestart().stabilityMillis()).equals(stabilityInput)) {
            stabilityInput = Long.toString(nextAdmin.nextRestart().stabilityMillis());
        }
        admin = nextAdmin;
        waiting = nextWaiting;
        if (refreshPage) send(Action.PAGE, page, 0, Optional.empty());
        rebuild();
    }

    private void closeRevoked() {
        pending = null;
        projection = null;
        clearSelection();
        feedback = null;
        stabilityInput = null;
        page = 1;
        scroll.reset();
        goBack();
    }

    private void clearSelection() {
        selected = null;
        inspection = null;
        selectionMissing = false;
    }

    @Override public void removed() {
        refreshOnOpen = true;
        pending = null;
        super.removed();
    }

    @Override public void refreshFromView(java.util.Set<UiDomain> changes) {
        if (changes.contains(UiDomain.LOBBY_STATUS) || changes.contains(UiDomain.CONTEXT)) refreshFromView();
    }

    @Override public void tick() {
        super.tick();
        boolean timedOut = pending != null && ++pendingTicks >= 200;
        if (timedOut) {
            feedback = new LobbyReleaseBrowserResult(roomEpoch, pending.requestId(), Status.BUSY, Optional.empty(), Optional.empty(), Optional.empty());
            pending = null;
            rebuild();
        }
        if (admin != null && projection != null && projection.generation() < admin.inventoryGeneration() && pending == null) {
            if (send(Action.PAGE, page, 0, Optional.empty())) rebuild();
        }
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (projection == null || y < 71 || y >= 71 + listHeight
                || !scroll.scroll(vertical, projection.rows().size() * ROW_HEIGHT, listHeight)) {
            return super.mouseScrolled(x, y, horizontal, vertical);
        }

        rebuild();
        return true;
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        int left = (width - Math.min(412, width - 16)) / 2;
        var row = selectedRow();
        var details = row == null ? Component.empty() : Component.translatable(KEY + "source", row.templateId(),
            row.metadataRevision(), row.artifactRevision());
        if (row != null) {
            if (row.selected()) details.append(" ").append(text("selected"));
            if (row.installed()) details.append(" ").append(text("installed"));
            if (row.ready()) details.append(" ").append(text("ready"));
            if (row.stable()) details.append(" ").append(text("stable"));
        }
        var summary = pending != null ? text("pending")
            : selectionMissing ? text("selection_missing")
            : feedback != null && feedback.status() != Status.PAGE ? describe(feedback)
            : inspection != null ? describe(inspection)
            : projection != null && !projection.complete() ? text("inventory_incomplete")
            : projection != null ? Component.translatable(KEY + "page", page, projection.pageCount()) : text("inventory_incomplete");
        graphics.text(font, font.plainSubstrByWidth(summary.getString(), width - left * 2), left, 27, 0xffffffff);
        var secondary = pending == null && feedback != null && feedback.incident().isPresent()
            ? Component.translatable("lobby.veiled.diagnostic.incident", feedback.incident().orElseThrow().toString()) : details;
        graphics.text(font, font.plainSubstrByWidth(secondary.getString(), width - left * 2), left, 37, 0xffdddddd);
    }

    private static Component describe(LobbyReleaseBrowserResult result) {
        var message = Component.translatable(KEY + "result." + result.status().name().toLowerCase(Locale.ROOT));
        result.incident().ifPresent(id -> message.append(" ").append(id.toString()));
        return message;
    }

    private static Component text(String suffix) { return Component.translatable(KEY + suffix); }

    @Override public boolean isPauseScreen() { return false; }
}
