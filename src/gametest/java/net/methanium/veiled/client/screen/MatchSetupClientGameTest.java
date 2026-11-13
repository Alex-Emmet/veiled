package net.methanium.veiled.client.screen;

import java.util.List;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.*;
import net.methanium.veiled.config.*;
import net.methanium.veiled.network.view.*;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.gui.screens.inventory.InventoryScreen;
import net.minecraft.client.input.KeyEvent;
import net.minecraft.network.chat.Component;

@SuppressWarnings("UnstableApiUsage")
public final class MatchSetupClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && ClientBookReferenceState.view() != null);
            world.getServer().runOnServer(server -> server.getPlayerList().op(
                new net.minecraft.server.players.NameAndId(server.getPlayerList().getPlayers().getFirst().getGameProfile()),
                java.util.Optional.of(net.minecraft.server.permissions.LevelBasedPermissionSet.MODERATOR), java.util.Optional.empty()));
            context.waitFor(client -> ClientLobbySetupAccessState.canOpen());
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            context.waitFor(client -> client.gui.screen() instanceof SetupDashboardScreen && ClientRosterSetupState.view() != null);
            context.runOnClient(client -> {
                ClientLobbySetupAccessState.update(false);
                client.gui.setScreen(new InventoryScreen(client.player));
            });
            context.waitFor(client -> client.gui.screen() == null);
            world.getServer().runOnServer(server -> server.getPlayerList().getPlayers().getFirst()
                .setGameMode(net.minecraft.world.level.GameType.CREATIVE));
            context.waitFor(client -> client.player.isCreative() && client.player.hasInfiniteMaterials());
            context.runOnClient(client -> {
                ClientLobbySetupAccessState.update(true);
                var position = new MapEditorRegionView(client.player.getX(), client.player.getY(), client.player.getZ(), 1, 0, 0);
                ClientMapEditorState.update(new MapEditorView(java.util.UUID.randomUUID(), 1, "setup_priority",
                    client.level.dimension().identifier().toString(), new MapEditorAreaView(client.player.getX(), client.player.getZ(), 3),
                    position, List.of(), List.of(), List.of()));
                client.gui.setScreen(new InventoryScreen(client.player));
            });
            context.waitFor(client -> client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen);
            context.runOnClient(client -> {
                ClientMapEditorState.clear(); ClientLobbySetupAccessState.update(false);
                client.gui.setScreen(new InventoryScreen(client.player));
            });
            context.waitFor(client -> client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen);
            context.runOnClient(client -> {
                ClientLobbySetupAccessState.update(true);
                client.gui.setScreen(new InventoryScreen(client.player));
            });
            context.waitFor(client -> client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.CreativeModeInventoryScreen);
            world.getServer().runOnServer(server -> server.getPlayerList().getPlayers().getFirst()
                .setGameMode(net.minecraft.world.level.GameType.ADVENTURE));
            context.waitFor(client -> !client.player.isCreative() && !client.player.hasInfiniteMaterials());
            context.runOnClient(client -> {
                ClientLobbySetupAccessState.update(true);
                var maps = java.util.stream.IntStream.range(0, 18).mapToObj(i ->
                    new MatchSetupMapView("map_" + i, "Map " + i, 12, 2, true, List.of())).toList();
                var setup = ClientMatchSetupState.view();
                var warning = new MatchSetupIssueView(net.methanium.veiled.map.validation.IssueSeverity.WARNING,
                    "roster.synergy.no_instigator_night_kill.unusable.possible", "roster", SetupIssueDestination.ROLES,
                    List.of("sage"));
                ClientMatchSetupState.update(new MatchSetupView(Long.MAX_VALUE, setup.roster(), "map_0", 0, 0, 0, 0, 0,
                    setup.participants(), maps, List.of(warning), setup.locatorBarMode(), setup.defaultLocatorBarMode(), false));
                var roster = ClientRosterSetupState.view();
                ClientRosterSetupState.update(new RosterSetupView(Long.MAX_VALUE, roster.sourcePresetId(), roster.playerCount(),
                    roster.presets(), roster.archetypes(), roster.roles(), List.of(new RoleSetupIssueView(
                        RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments()))));
                var defaults = GameConfigs.standard();
                var settings = GameSettingCatalog.all().stream().map(key -> new GameSettingEntryView(key.id(),
                    key.format(key.configuredValue(defaults)), null, key.format(key.configuredValue(defaults)), key.type().name(),
                    key.inputValue(key.configuredValue(defaults)), key.inputValue(key.configuredValue(defaults)))).toList();
                ClientGameSettingsState.update(new GameSettingsView(Long.MAX_VALUE, "map_0", settings, List.of()));
                atomicFixture(ClientMatchSetupState.view());
                checkLoadingRecovery(client);
                var previousLanguage = net.minecraft.locale.Language.getInstance();
                try {
                    for (String locale : List.of("en_us", "de_de")) {
                        var translations = new java.util.HashMap<String, String>();
                        try (var stream = getClass().getResourceAsStream("/assets/veiled/lang/" + locale + ".json")) {
                            net.minecraft.locale.Language.loadFromJson(java.util.Objects.requireNonNull(stream), translations::put);
                        } catch (java.io.IOException error) { throw new java.io.UncheckedIOException(error); }
                        net.minecraft.locale.Language.inject(new net.minecraft.locale.Language() {
                            @Override public String getOrDefault(String key, String fallback) {
                                return translations.getOrDefault(key, previousLanguage.getOrDefault(key, fallback));
                            }
                            @Override public boolean has(String key) { return translations.containsKey(key) || previousLanguage.has(key); }
                            @Override public boolean isDefaultRightToLeft() { return false; }
                            @Override public net.minecraft.util.FormattedCharSequence getVisualOrder(net.minecraft.network.chat.FormattedText text) {
                                return previousLanguage.getVisualOrder(text);
                            }
                        });
                        for (int[] size : List.of(new int[] {320, 240}, new int[] {426, 240}, new int[] {640, 360}, new int[] {854, 480}))
                            checkLayoutAndNavigation(client, size[0], size[1]);
                    }
                } finally { net.minecraft.locale.Language.inject(previousLanguage); }
                checkPrivateRoomNavigation(client);
                checkConnectionOwnership(client);
                client.gui.setScreen(null);
            });
        }
    }

    private static void checkLayoutAndNavigation(Minecraft client, int width, int height) {
        var root = new SetupDashboardScreen();
        client.gui.setScreen(root); root.resize(width, height);
        Button start = button(root, Component.translatable("screen.veiled.match_setup.start").getString());
        if (!start.active) throw new AssertionError("Authorized cached configuration did not enable Start immediately");
        root.tick();
        if (!button(root, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Compatibility warnings disabled Start");
        var readyView = ClientMatchSetupState.view();
        var failure = new MatchSetupIssueView(net.methanium.veiled.map.validation.IssueSeverity.ERROR,
            "error.veiled.map.action_handled_elsewhere", "runtime", SetupIssueDestination.RUNTIME, List.of());
        ClientMatchSetupState.update(new MatchSetupView(readyView.revision(), readyView.roster(), readyView.selectedMapId(),
            readyView.overrideCount(), readyView.timingOverrideCount(), readyView.ruleOverrideCount(), readyView.advancedOverrideCount(),
            readyView.roleOverrideCount(), readyView.participants(), readyView.maps(), List.of(failure),
            readyView.locatorBarMode(), readyView.defaultLocatorBarMode(), readyView.locatorBarOverridden()));
        atomicFixture(ClientMatchSetupState.view());
        root.refreshFromMatchSetup();
        if (button(root, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("A server runtime error did not disable Start");
        ClientMatchSetupState.update(readyView); atomicFixture(readyView); root.refreshFromMatchSetup();
        root.showMaps();
        for (int step = 0; step < 24; step++) {
            assertBounds(root);
            for (var child : root.children()) if (child instanceof AbstractWidget widget && !widget.visible
                    && widget.isMouseOver(widget.getX() + 1, widget.getY() + 1))
                throw new AssertionError("Clipped setup widget remained clickable");
            root.mouseScrolled(width / 2.0, 50, 0, -1);
        }
        var roles = new RosterSetupScreen(root);
        client.gui.setScreen(roles); roles.resize(width, height); assertBounds(roles);
        long roleRows = roles.children().stream().filter(child -> child instanceof Button b && b.getMessage().getString().startsWith("[")).count();
        if (roleRows == 0) throw new AssertionError("Roster has no usable rows at " + width + "x" + height);
        EditBox search = roles.children().stream().filter(EditBox.class::isInstance).map(EditBox.class::cast).findFirst().orElseThrow();
        roles.setFocused(search); search.setValue("witch");
        roles.keyPressed(inventory());
        if (client.gui.screen() != roles) throw new AssertionError("The inventory binding intercepted text-field typing");
        if (roles.getFocused() != search || !roles.children().contains(search)) throw new AssertionError("Filtering replaced the focused search box");
        search.setCursorPosition(2); roles.refresh();
        if (!(roles.getFocused() instanceof EditBox refreshed) || refreshed.getCursorPosition() != 2 || !refreshed.getValue().equals("witch"))
            throw new AssertionError("Snapshot refresh lost the search cursor or query");
        search = (EditBox) roles.getFocused(); search.setValue("");
        var role = ClientRosterSetupState.view().roles().getFirst().role();
        checkBack(client, new RoleInfoScreen(roles, role), roles, width, height);
        checkBack(client, new RoleSetupIssueScreen(roles, ClientRosterSetupState.view().issues(), 0), roles, width, height);
        checkBack(client, new MapOverrideChoiceScreen(root, ClientMatchSetupState.view().maps().getFirst()), root, width, height);
        checkBack(client, new SetupConfirmScreen(root, Component.literal("Confirm fixture"), () -> {}), root, width, height);
        checkBack(client, new SetupGameSettingsScreen(root), root, width, height);
        checkBack(client, roles, root, width, height);
        checkSettingsDraft(client, root, width, height);
        client.gui.setScreen(root); root.resize(width, height); root.keyPressed(inventory());
        if (client.gui.screen() != null) throw new AssertionError("Inventory did not close the setup root");
        client.gui.setScreen(root); root.keyPressed(escape());
        if (client.gui.screen() != null) throw new AssertionError("Escape did not close the setup root");
    }

    private static void checkPrivateRoomNavigation(Minecraft client) {
        var previous = ClientRoomState.view();
        try {
            ClientRoomState.update(new RoomView(previous.roomEpoch(), previous.roomRevision() + 1, WaitingMode.PRIVATE_ROOM,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, new SetupCapabilities(true, false, false, false),
                previous.configRevision(), previous.editorContextRevision(), previous.rosterRevision(), previous.publicRulesRevision(),
                previous.players(), previous.startStatus(), null, previous.resultMatchId(),previous.waitingCycle(),previous.selectionRevision()));
            ClientRoomSession.accept(ClientRoomState.view());
            RoomNavigation.surfaceChanged();
            var root = RoomNavigation.root();
            if (client.gui.screen() != root || client.gui.screen() instanceof net.minecraft.client.gui.screens.inventory.AbstractContainerScreen<?>)
                throw new AssertionError("Private room did not use a container-independent root");
            client.gui.setScreen(null);
            if (client.gui.screen() != root) throw new AssertionError("Null screen escaped the private room guard");
            click(root, button(root, Component.translatable("screen.veiled.room.presence").getString()));
            if (!(client.gui.screen() instanceof RoomPresenceScreen)) throw new AssertionError("Book panel swallowed the room navigation click");
            client.gui.screen().onClose();
            click(root, button(root, Component.translatable("screen.veiled.room.maps").getString()));
            if (root.children().stream().noneMatch(PublishedCartographyBrowser.class::isInstance))
                throw new AssertionError("Room maps navigation did not select the catalogue");
            root.keyPressed(escape());
            if (!(client.gui.screen() instanceof RoomOptionsScreen options)) throw new AssertionError("Escape did not open room options");
            options.resize(320, 240); assertBounds(options);
            click(options, button(options, Component.translatable("screen.veiled.room.exit").getString()));
            if (!(client.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen))
                throw new AssertionError("A guest could not open the exit confirmation");
            client.gui.setScreen(options);
            options.onClose();
            if (client.gui.screen() != root) throw new AssertionError("Room options did not return to the room");
            root.showMaps(); root.keyPressed(inventory());
            if (client.gui.screen() != root) throw new AssertionError("Inventory escaped the private room");
            client.gui.setScreen(new InventoryScreen(client.player));
            if (client.gui.screen() != root) throw new AssertionError("Vanilla inventory escaped the room guard");
            net.methanium.veiled.client.voice.SvcClientUiAdapter.open(root);
            if (!net.methanium.veiled.client.voice.SvcClientUiAdapter.permitted(client.gui.screen()))
                throw new AssertionError("Pinned voice onboarding or controls are unreachable");
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null);
            if (client.gui.screen() != null) throw new AssertionError("Disconnect could not escape the room guard");
        } finally {
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null); RoomNavigation.clear();
            ClientRoomState.clear(); ClientRoomState.update(previous);
            ClientRoomSession.accept(previous);
        }
    }

    private static void checkConnectionOwnership(Minecraft client) {
        var projection=ClientRoomState.view();
        var actual=client.getConnection().getConnection();
        var oldConnection=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.CLIENTBOUND);
        var replacement=new net.minecraft.network.Connection(net.minecraft.network.protocol.PacketFlow.CLIENTBOUND);
        try {
            Object oldAttempt=new Object();
            var old=ClientRoomSession.begin(oldAttempt);ClientRoomSession.bind(oldConnection);ClientRoomSession.beginClosing(old);
            Object nextAttempt=new Object();
            var next=ClientRoomSession.begin(nextAttempt);ClientRoomSession.bind(replacement);
            if(!ClientRoomSession.owns(next,replacement) || ClientRoomSession.owns(old,oldConnection))throw new AssertionError("Cancelled connection retained ownership");
            if(ClientRoomSession.disconnected(oldConnection))throw new AssertionError("Old disconnect closed a replacement");
            ClientRoomSession.bind(replacement);
            if(!ClientRoomSession.ownsAttempt(next,nextAttempt))throw new AssertionError("Binding invalidated the initiating attempt");
            client.gui.setScreen(null);
            if(!(client.gui.screen() instanceof RoomJoiningScreen))throw new AssertionError("Delayed room projection exposed gameplay");
        } finally {
            ClientRoomSession.disconnected(replacement);ClientRoomSession.bind(actual);
            ClientRoomState.update(projection);ClientRoomSession.accept(projection);RoomNavigation.clear();
            client.gui.setScreen(null);
        }
    }

    private static void atomicFixture(MatchSetupView view) {
        var current = ClientSetupSnapshotState.current();
        ClientSetupSnapshotState.update(new net.methanium.veiled.network.payload.setup.SetupSnapshotPayload(
            net.methanium.veiled.client.ClientRoomState.view().roomEpoch(), ClientRoomState.view().configRevision(),
            ClientRoomState.view().editorContextRevision(), ClientRoomState.view().rosterRevision(),
            net.methanium.veiled.network.payload.setup.SetupSnapshotPayload.PUSH, current == null ? 1 : current.revision() + 1,
            view, ClientRosterSetupState.view(), ClientGameSettingsState.view(), List.of(), false));
    }

    private static java.util.UUID pendingRequest() {
        try {
            var field = ClientSetupRecovery.class.getDeclaredField("pending");
            field.setAccessible(true);
            return (java.util.UUID) field.get(null);
        } catch (ReflectiveOperationException failure) { throw new AssertionError(failure); }
    }

    private static void checkLoadingRecovery(Minecraft client) {
        var cached = ClientSetupSnapshotState.available();
        ClientSetupSnapshotState.clear();
        ClientSetupRecovery.clear();
        var screen = new SetupDashboardScreen();
        client.gui.setScreen(screen);
        ClientSetupRecovery.tick(client); screen.tick();
        var first = pendingRequest();
        for (int tick = 0; tick < 320; tick++) { ClientSetupRecovery.tick(client); screen.tick(); }
        var retry = button(screen, Component.translatable("screen.veiled.setup.retry").getString());
        if (button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Timed out screen enabled Start from cached data");
        button(screen, Component.translatable("gui.veiled.back").getString());
        click(screen, retry);
        screen.tick();
        var current = pendingRequest();
        if (first.equals(current)) throw new AssertionError("Retry reused an old request ID");
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.SetupSnapshotFailurePayload(first, "error.veiled.setup.unavailable"));
        if (!current.equals(pendingRequest())) throw new AssertionError("Stale failure cancelled the current request");
        ClientSetupSnapshotState.update(cached);
        ClientSetupRecovery.accepted(cached); screen.tick();
        if (!button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Equal-revision response did not release loading");
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.SetupSnapshotFailurePayload(current, "error.veiled.setup.unavailable"));
        if (!button(screen, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("Late failure replaced a successful snapshot");
        var rejected = new SetupDashboardScreen();
        ClientSetupSnapshotState.clear(); ClientSetupRecovery.clear();
        client.gui.setScreen(rejected);
        ClientSetupRecovery.tick(client); rejected.tick();
        ClientSetupRecovery.failed(new net.methanium.veiled.network.payload.setup.SetupSnapshotFailurePayload(pendingRequest(), "error.veiled.setup.unavailable"));
        rejected.tick();
        button(rejected, Component.translatable("screen.veiled.setup.retry").getString());
        rejected.keyPressed(escape());
        if (client.gui.screen() != null) throw new AssertionError("Error screen could not close");
        ClientSetupSnapshotState.update(cached); ClientSetupRecovery.accepted(cached);
    }

    private static void checkSettingsDraft(Minecraft client, Screen back, int width, int height) {
        var settings = new SetupGameSettingsScreen(back);
        client.gui.setScreen(settings); settings.resize(width, height);
        EditBox value = settings.children().stream().filter(child -> child instanceof EditBox box && box.getY() > 76)
            .map(EditBox.class::cast).findFirst().orElseThrow();
        settings.setFocused(value); value.setValue("6m30s"); value.setCursorPosition(2);
        settings.refreshFromGameSettings();
        if (!(settings.getFocused() instanceof EditBox refreshed) || !refreshed.getValue().equals("6m30s") || refreshed.getCursorPosition() != 2)
            throw new AssertionError("Live settings refresh lost pending text or cursor");
        var pending = settings.draft.changes();
        EditBox search = settings.children().stream().filter(child -> child instanceof EditBox box && box.getY() == 56)
            .map(EditBox.class::cast).findFirst().orElseThrow();
        settings.setFocused(search); search.setValue("no_matching_setting");
        ((EditBox) settings.getFocused()).setCursorPosition(3);
        settings.refreshFromGameSettings();
        if (!(settings.getFocused() instanceof EditBox refreshedSearch) || refreshedSearch.getCursorPosition() != 3
                || !refreshedSearch.getValue().equals("no_matching_setting") || !pending.equals(settings.draft.changes()))
            throw new AssertionError("Setting search lost focus, cursor, query, or hidden drafts");
        refreshedSearch.setValue(""); settings.clearFocus();
        for (int i = 0; i < 6; i++) {
            Button category = settings.children().stream().filter(child -> child instanceof Button b && b.getY() == 30 && b.getWidth() > 24)
                .map(Button.class::cast).findFirst().orElseThrow();
            click(settings, category); assertBounds(settings);
        }
        if (!pending.equals(settings.draft.changes())) throw new AssertionError("Category navigation discarded pending edits");
        settings.clearFocus(); settings.keyPressed(inventory());
        if (client.gui.screen() != back || !pending.equals(SetupDashboardModel.get().settings.changes()))
            throw new AssertionError("Returning to the dashboard lost the shared draft");
        var reopened = new SetupGameSettingsScreen(back);
        client.gui.setScreen(reopened); reopened.resize(width, height);
        if (!pending.equals(reopened.draft.changes())) throw new AssertionError("Reopening settings lost the shared draft");
        SetupDashboardModel.get().discard();
        if (!reopened.draft.empty()) throw new AssertionError("Discard did not clear the shared draft");
        reopened.onClose();
    }

    private static void checkBack(Minecraft client, Screen screen, Screen back, int width, int height) {
        client.gui.setScreen(screen); screen.resize(width, height); assertBounds(screen);
        screen.keyPressed(inventory());
        if (client.gui.screen() != back) throw new AssertionError("Inventory did not go Back from " + screen.getClass());
        client.gui.setScreen(screen); screen.resize(width, height); screen.keyPressed(escape());
        if (client.gui.screen() != back) throw new AssertionError("Escape did not go Back from " + screen.getClass());
    }
    private static void assertBounds(Screen screen) {
        if (screen.isPauseScreen()) throw new AssertionError("Setup must not pause server-side configuration updates");
        for (var child : screen.children()) if (child instanceof AbstractWidget widget && widget.visible) {
            if (widget.getX() < 0 || widget.getY() < 0 || widget.getX() + widget.getWidth() > screen.width
                    || widget.getY() + widget.getHeight() > screen.height)
                throw new AssertionError("Widget outside " + screen.width + "x" + screen.height + " in " + screen.getClass());
        }
    }
    private static Button button(Screen screen, String text) {
        return screen.children().stream().filter(child -> child instanceof Button b && b.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow();
    }
    private static void click(Screen screen, AbstractWidget widget) {
        screen.mouseClicked(BookAndLetterClientGameTest.click(widget.getX() + widget.getWidth() / 2, widget.getY() + widget.getHeight() / 2), false);
    }
    private static KeyEvent inventory() { return new KeyEvent(InputConstants.KEY_E, 0, 0); }
    private static KeyEvent escape() { return new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0); }
}
