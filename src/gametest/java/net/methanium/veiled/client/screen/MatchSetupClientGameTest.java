package net.methanium.veiled.client.screen;

import net.methanium.veiled.connection.JoinState;

import static net.methanium.veiled.client.screen.setup.room.RoomTestAccess.assertBounds;
import static net.methanium.veiled.client.screen.setup.room.RoomTestAccess.checkBack;
import net.methanium.veiled.client.screen.setup.dashboard.SetupConfirmScreen;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardScreen;
import net.methanium.veiled.client.screen.cartography.editor.MapOverrideChoiceScreen;

import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.settings.GameSettingCatalog;
import net.methanium.veiled.client.screen.book.screen.RoleInfoScreen;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;
import net.methanium.veiled.client.screen.book.workspace.LocalBookAndLetterScreen;

import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.setup.settings.SetupGameSettingsScreen;

import net.methanium.veiled.client.screen.setup.roster.RoleSetupIssueScreen;
import net.methanium.veiled.client.screen.setup.roster.RosterSetupScreen;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.List;
import net.methanium.veiled.client.screen.setup.settings.SettingsScreenTestAccess;
import com.mojang.blaze3d.platform.InputConstants;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.*;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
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
            var operator = new net.methanium.veiled.fixtures.OperatorElevation();
            try {
            context.waitFor(client -> client.player != null && ClientBookReferenceState.view() != null);
            world.getServer().runOnServer(server -> operator.grant(server, server.getPlayerList().getPlayers().getFirst()));
            context.waitFor(client -> ClientLobbySetupAccessState.canOpen());
            SetupRecoveryClientScenario.commandsAndMutation(context, world.getServer());
            context.runOnClient(client -> client.gui.setScreen(new InventoryScreen(client.player)));
            context.waitFor(client -> client.gui.screen() instanceof SetupDashboardScreen && ClientSetupSnapshotState.roster() != null);
            context.runOnClient(client -> {
                ClientLobbySetupAccessState.update(false);
                client.gui.setScreen(new InventoryScreen(client.player));
            });
            context.waitFor(client -> client.gui.screen() instanceof InventoryScreen);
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
                var setup = ClientSetupSnapshotState.match();
                var warning = new MatchSetupIssueView(net.methanium.veiled.map.validation.IssueSeverity.WARNING,
                    "roster.synergy.no_instigator_night_kill.unusable.possible", "roster", SetupIssueDestination.ROLES,
                    List.of("sage"));
                var matchFixture = new MatchSetupView(Long.MAX_VALUE, setup.roster(), "map_0", 0, 0, 0, 0, 0,
                    setup.participants(), maps, List.of(warning), setup.locatorBarMode(), setup.defaultLocatorBarMode(), false);
                var roster = ClientSetupSnapshotState.roster();
                var rosterFixture = new RosterSetupView(Long.MAX_VALUE, roster.sourcePresetId(), roster.playerCount(),
                    roster.presets(), roster.archetypes(), roster.roles(), List.of(new RoleSetupIssueView(
                        RoleSetupIssueSeverity.WARNING, warning.code(), warning.arguments())));
                var defaults = GameConfigs.standard();
                var settings = GameSettingCatalog.all().stream().map(key -> new GameSettingEntryView(key.id(),
                    key.format(key.configuredValue(defaults)), null, key.format(key.configuredValue(defaults)), key.type().name(),
                    key.inputValue(key.configuredValue(defaults)), key.inputValue(key.configuredValue(defaults)))).toList();
                atomicFixture(matchFixture, rosterFixture, new GameSettingsView(Long.MAX_VALUE, "map_0", settings, List.of()));
                RosterCounterClientScenario.run(client);
                SetupRecoveryClientScenario.run(client);
                for (String locale : List.of("en_us", "de_de")) {
                    net.methanium.veiled.client.support.ClientTestLanguage.withLanguage(getClass(), locale, () -> {
                        for (int[] size : List.of(new int[] {320, 240}, new int[] {426, 240}, new int[] {640, 360}, new int[] {854, 480}))
                            checkLayoutAndNavigation(client, size[0], size[1]);
                    });
                }
                checkOwnerPrivateNavigation(client);
                checkContextualRoomNavigation(client);
                checkRulesEditorState(client);
                checkPrivateRoomNavigation(client);
                checkConnectionOwnership(client);
                client.gui.setScreen(null);
            });
            } finally {
                try { world.getServer().runOnServer(operator::restore); }
                finally { context.runOnClient(client -> SetupDashboardModel.clear()); }
            }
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
        var readyView = ClientSetupSnapshotState.match();
        var failure = new MatchSetupIssueView(net.methanium.veiled.map.validation.IssueSeverity.ERROR,
            "error.veiled.map.action_handled_elsewhere", "runtime", SetupIssueDestination.RUNTIME, List.of());
        var blockedView = new MatchSetupView(readyView.revision(), readyView.roster(), readyView.selectedMapId(),
            readyView.overrideCount(), readyView.timingOverrideCount(), readyView.ruleOverrideCount(), readyView.advancedOverrideCount(),
            readyView.roleOverrideCount(), readyView.participants(), readyView.maps(), List.of(failure),
            readyView.locatorBarMode(), readyView.defaultLocatorBarMode(), readyView.locatorBarOverridden());
        atomicFixture(blockedView, ClientSetupSnapshotState.roster(), ClientSetupSnapshotState.settings());
        root.refreshFromMatchSetup();
        if (button(root, Component.translatable("screen.veiled.match_setup.start").getString()).active)
            throw new AssertionError("A server runtime error did not disable Start");
        atomicFixture(readyView, ClientSetupSnapshotState.roster(), ClientSetupSnapshotState.settings()); root.refreshFromMatchSetup();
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
        long roleRows = roles.children().stream().filter(child -> child instanceof Button b && b.visible && b.getMessage().getString().startsWith("[")).count();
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
        var role = ClientSetupSnapshotState.roster().roles().getFirst().role();
        checkBack(client, new RoleInfoScreen(roles, role), roles, width, height);
        checkBack(client, new RoleSetupIssueScreen(roles, ClientSetupSnapshotState.roster().issues(), 0), roles, width, height);
        checkBack(client, new MapOverrideChoiceScreen(root, ClientSetupSnapshotState.match().maps().getFirst()), root, width, height);
        checkBack(client, new SetupConfirmScreen(root, Component.literal("Confirm fixture"), () -> {}), root, width, height);
        checkBack(client, new SetupGameSettingsScreen(root), root, width, height);
        checkBack(client, roles, root, width, height);
        checkSettingsDraft(client, root, width, height);
        client.gui.setScreen(root); root.resize(width, height); root.keyPressed(inventory());
        if (client.gui.screen() != null) throw new AssertionError("Inventory did not close the setup root");
        client.gui.setScreen(root); root.keyPressed(escape());
        if (client.gui.screen() != null) throw new AssertionError("Escape did not close the setup root");
    }

    static RoomView privateProjection(RoomView base, long revision, SetupCapabilities capabilities,
            RoomStage stage, PlayerSurface surface, List<RoomPlayerView> players) {
        return new RoomView(base.roomEpoch(), revision, WaitingMode.PRIVATE_ROOM, stage, surface, capabilities,
            base.configRevision(), base.editorContextRevision(), base.rosterRevision(), base.publicRulesRevision(),
            players, base.startStatus(), null, base.resultMatchId(), base.waitingCycle(), base.selectionRevision());
    }

    static void acceptNavigation(RoomView view) {
        if (!ClientRoomState.update(view)) throw new AssertionError("Fixture projection rejected");
        ClientRoomSession.accept(view);
        RoomNavigation.surfaceChanged();
    }

    private static void checkOwnerPrivateNavigation(Minecraft client) {
        var previous = java.util.Objects.requireNonNull(ClientRoomState.view());
        var owner = new SetupCapabilities(true, true, true, true);
        try {
            var view = privateProjection(previous, previous.roomRevision() + 1, owner,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, previous.players());
            acceptNavigation(view);
            var root = RoomNavigation.root();
            var dashboard = new SetupDashboardScreen();
            client.gui.setScreen(dashboard);
            var settings = new SetupGameSettingsScreen(dashboard);
            client.gui.setScreen(settings);
            settings.resize(320, 240);
            var field = settings.children().stream().filter(child -> child instanceof EditBox box && box.getY() > 76)
                .map(EditBox.class::cast).findFirst().orElseThrow();
            settings.setFocused(field); field.setValue("6m30s"); field.setCursorPosition(2);
            var players = new java.util.ArrayList<>(view.players());
            players.add(new RoomPlayerView(java.util.UUID.randomUUID(), "Routing fixture",
                net.methanium.veiled.connection.JoinState.UNDECIDED, true, false,
                net.methanium.veiled.network.view.setup.room.LobbyPresence.PRIVATE_WAITING,
                net.methanium.veiled.network.view.setup.room.ReadyState.UNAVAILABLE, false));
            var next = privateProjection(view, view.roomRevision() + 1, owner, RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, players);
            acceptNavigation(next);
            if (client.gui.screen() != settings || settings.getFocused() != field || field.getCursorPosition() != 2
                    || !field.getValue().equals("6m30s")) throw new AssertionError("Room update lost private settings draft");
            if (ClientRoomState.update(view) || ClientRoomState.update(next)) throw new AssertionError("Stale room projection accepted");
            settings.onClose();
            if (client.gui.screen() != dashboard) throw new AssertionError("Settings lost dashboard parent");
            var roles = new RosterSetupScreen(dashboard);
            client.gui.setScreen(roles);
            var afterRoles = privateProjection(next, next.roomRevision() + 1, owner, RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, players);
            acceptNavigation(afterRoles);
            if (client.gui.screen() != roles) throw new AssertionError("Room update replaced private roles");
            roles.onClose();
            if (client.gui.screen() != dashboard) throw new AssertionError("Roles lost dashboard parent");
            var confirmation = new SetupConfirmScreen(dashboard, Component.literal("Confirm fixture"), () -> {});
            client.gui.setScreen(confirmation);
            var afterConfirm = privateProjection(afterRoles, afterRoles.roomRevision() + 1, owner, RoomStage.PREPARING,
                PlayerSurface.PRIVATE_ROOM, players);
            acceptNavigation(afterConfirm);
            if (client.gui.screen() != confirmation) throw new AssertionError("Preparation replaced setup confirmation");
            confirmation.onClose();
            var compatibility = net.methanium.veiled.hosting.HostCompatibility.current(List.of("minecraft:overworld"))
                .withRuntimePreparationFormat(null);
            var release = new net.methanium.veiled.hosting.catalogue.release.MapRelease("a".repeat(64), "Fixture", "", 4,
                new net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection("a".repeat(64), "fixture", 1, "fixture", 1), 100,
                compatibility, null, null, 3);
            var launch = new net.methanium.veiled.hosting.HostLaunchRequest(java.util.UUID.randomUUID(),
                net.methanium.veiled.hosting.HostLaunchRequest.LaunchMode.HOST_SELECTED, release,
                net.methanium.veiled.hosting.HostLaunchRequest.OverridePolicy.PRESERVE);
            var host = new net.methanium.veiled.client.hosting.HostController(launch,
                net.methanium.veiled.hosting.protocol.session.SharingMode.LAN_ONLY,
                net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy.values()[0], dashboard);
            var sharing = RoomNavigation.child(dashboard, new net.methanium.veiled.client.hosting.HostControlsScreen(dashboard, host));
            var stop = RoomNavigation.child(sharing, new net.minecraft.client.gui.screens.ConfirmScreen(ignored -> {},
                Component.literal("Stop"), Component.literal("Confirm")));
            var rootSharing = RoomNavigation.child(root, new net.methanium.veiled.client.hosting.HostControlsScreen(root, host));
            var sharingOnly = privateProjection(afterConfirm, afterConfirm.roomRevision() + 1,
                new SetupCapabilities(true, false, false, true), RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, players);
            if (!ClientRoomState.update(sharingOnly)) throw new AssertionError("Sharing-only projection rejected");
            ClientRoomSession.accept(sharingOnly);
            if (!RoomNavigation.permitted(sharing) || !RoomNavigation.permitted(stop) || !RoomNavigation.permitted(rootSharing))
                throw new AssertionError("Setup revocation removed sharing access");
            if (RoomNavigation.permitted(dashboard)) throw new AssertionError("Setup revocation retained dashboard lease");
            var noSharing = privateProjection(sharingOnly, sharingOnly.roomRevision() + 1,
                new SetupCapabilities(true, false, false, false), RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, players);
            if (!ClientRoomState.update(noSharing)) throw new AssertionError("Sharing revocation rejected");
            if (RoomNavigation.permitted(sharing) || RoomNavigation.permitted(stop)) throw new AssertionError("Sharing revocation retained lease");
            ClientRoomSession.accept(noSharing); RoomNavigation.surfaceChanged();
            if (client.gui.screen() != root) throw new AssertionError("Setup revocation did not return to room");
        } finally {
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null); RoomNavigation.clear();
            ClientRoomState.clear(); ClientRoomState.update(previous); ClientRoomSession.accept(previous);
        }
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
            var layout = net.methanium.veiled.client.screen.setup.room.RoomTestAccess.measure(320, 240);
            if (layout.header().bottom() != layout.navigation().top() || layout.navigation().bottom() != layout.utilities().top() || layout.utilities().bottom() != layout.body().top()
                    || layout.body().bottom() != layout.status().top() || layout.actions().bottom() != layout.voice().top())
                throw new AssertionError("Room regions overlap or leave gaps");
            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.map");
            if (client.gui.screen() != root || button(root, Component.translatable("screen.veiled.dashboard.browse_cartography").getString()) == null)
                throw new AssertionError("Map navigation did not retain the room shell");
            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.players");
            if (client.gui.screen() != root) throw new AssertionError("Lobby navigation left the room shell");
            RosterCounterClientScenario.checkLobbyEscape(root);
            root.resize(320, 240); assertBounds(root); click(root, button(root, Component.translatable("screen.veiled.room.exit").getString()));
            if (!(client.gui.screen() instanceof net.minecraft.client.gui.screens.ConfirmScreen))
                throw new AssertionError("A guest could not open the exit confirmation");
            client.gui.setScreen(root); root.onClose();
            if (client.gui.screen() != root) throw new AssertionError("Settings did not return to the room");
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

    private static void checkContextualRoomNavigation(Minecraft client) {
        var previous = java.util.Objects.requireNonNull(ClientRoomState.view());
        try {
            var view = privateProjection(previous, previous.roomRevision() + 1, new SetupCapabilities(true, true, true, true),
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, previous.players());
            acceptNavigation(view);
            var root = RoomNavigation.root();
            RoomNavigation.openBook();
            if (!(client.gui.screen() instanceof LocalBookAndLetterScreen book) || !RoomNavigation.permitted(book))
                throw new AssertionError("Book navigation did not finish on an owned reference screen");
            book.onClose();
            if (client.gui.screen() != root) throw new AssertionError("Book Back lost the private-room root");

            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.rules");
            RoomNavigation.openTerm(root, "fixture");
            if (!(client.gui.screen() instanceof LocalBookAndLetterScreen reference) || !RoomNavigation.permitted(reference))
                throw new AssertionError("Rules could not open a glossary reference");
            reference.onClose();
            if (client.gui.screen() != root) throw new AssertionError("Glossary Back lost the room");
            RoomNavigation.openTerm(root, "fixture");
            if (!(client.gui.screen() instanceof LocalBookAndLetterScreen)) throw new AssertionError("Glossary did not reopen");
            RoomNavigation.shortcut(inventory());
            if (client.gui.screen() != root) throw new AssertionError("Book shortcut lost the room");
            RoomNavigation.openTerm(root, "fixture");
            var revokedReference = client.gui.screen();
            var noEdit = privateProjection(view, view.roomRevision() + 1, new SetupCapabilities(true, false, false, true),
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, view.players());
            acceptNavigation(noEdit);
            if (RoomNavigation.permitted(revokedReference) || client.gui.screen() != root)
                throw new AssertionError("Glossary retained setup access after editing was revoked");

            var restored = privateProjection(noEdit, noEdit.roomRevision() + 1, new SetupCapabilities(true, true, true, true),
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, view.players());
            acceptNavigation(restored);
            var parent = RoomNavigation.setupChild(root, new SetupGameSettingsScreen(root));
            client.gui.setScreen(parent);
            net.methanium.veiled.client.voice.SvcClientUiAdapter.open(parent);
            var voice = client.gui.screen();
            if (!net.methanium.veiled.client.voice.SvcClientUiAdapter.permitted(voice))
                throw new AssertionError("Voice controls did not open from setup");
            var revoked = privateProjection(restored, restored.roomRevision() + 1, new SetupCapabilities(true, false, false, true),
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, view.players());
            acceptNavigation(revoked);
            if (client.gui.screen() != voice || !RoomNavigation.permitted(voice))
                throw new AssertionError("Editing revocation closed room-level voice controls");
            client.gui.setScreen(null);
            if (client.gui.screen() != root) throw new AssertionError("Voice controls returned to an unauthorized editor");
        } finally {
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null); RoomNavigation.clear();
            ClientRoomState.clear(); ClientRoomState.update(previous); ClientRoomSession.accept(previous);
        }
    }

    private static void checkRulesEditorState(Minecraft client) {
        var previous = java.util.Objects.requireNonNull(ClientRoomState.view());
        try {
            var owner = new SetupCapabilities(true, true, true, true);
            var view = privateProjection(previous, previous.roomRevision() + 1, owner,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, previous.players());
            acceptNavigation(view);
            var root = RoomNavigation.root();
            root.resize(320, 240);
            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.rules");
            var search = root.children().stream().filter(child -> child instanceof EditBox box && box.visible)
                .map(EditBox.class::cast).findFirst().orElseThrow();
            root.mouseClicked(BookAndLetterClientGameTest.click(search.getX() + 2, search.getY() + 2), false);
            search.setValue("timing");
            search.setCursorPosition(2);
            search.setHighlightPos(5);
            var updated = privateProjection(view, view.roomRevision() + 1, owner,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, view.players());
            acceptNavigation(updated);
            root.tick();
            if (!root.children().contains(search) || root.getFocused() != search || search.getCursorPosition() != 2
                    || !search.getHighlighted().equals("min"))
                throw new AssertionError("Room update lost rules search focus or selection");
            assertBounds(root);
            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.players");
            net.methanium.veiled.client.screen.setup.room.RoomTestAccess.selectSection(root, "screen.veiled.dashboard.rules");
            if (!root.children().contains(search) || root.getFocused() != search || search.getCursorPosition() != 2
                    || !search.getHighlighted().equals("min"))
                throw new AssertionError("Switching sections lost rules search focus or selection");
            assertBounds(root);
        } finally {
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null); RoomNavigation.clear();
            ClientRoomState.clear(); ClientRoomState.update(previous); ClientRoomSession.accept(previous);
        }
    }

    private static void checkConnectionOwnership(Minecraft client) {
        var projection=ClientRoomState.view();
        var retained = ClientSetupSnapshotState.current();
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
            if(!(net.methanium.veiled.client.screen.setup.room.RoomTestAccess.joining(client.gui.screen())))throw new AssertionError("Delayed room projection exposed gameplay");
            ClientRoomState.update(projection);
            ClientRoomSession.accept(projection);
            net.methanium.veiled.client.network.ClientPayloadDispatch.applyOwned(old, oldConnection,
                () -> ClientSetupDelivery.snapshot(client, retained));
            if (ClientSetupSnapshotState.current() != null)
                throw new AssertionError("Old connection installed setup for a replacement with the same room epoch");
        } finally {
            ClientRoomSession.disconnected(replacement);ClientRoomSession.bind(actual);
            ClientRoomState.update(projection);ClientRoomSession.accept(projection);RoomNavigation.clear();
            client.gui.setScreen(null);
        }
    }

    private static void atomicFixture(MatchSetupView view, RosterSetupView roster, GameSettingsView settings) {
        var current = ClientSetupSnapshotState.current();
        ClientSetupDelivery.snapshot(Minecraft.getInstance(), new net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload(
            net.methanium.veiled.client.setup.ClientRoomState.view().roomEpoch(), ClientRoomState.view().configRevision(),
            ClientRoomState.view().editorContextRevision(), ClientRoomState.view().rosterRevision(),
            net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload.PUSH, current == null ? 1 : current.revision() + 1,
            view, roster, settings, List.of(), false));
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
        var pending = SettingsScreenTestAccess.changes(settings);
        EditBox search = settings.children().stream().filter(child -> child instanceof EditBox box && box.getY() == 30)
            .map(EditBox.class::cast).findFirst().orElseThrow();
        settings.setFocused(search); search.setValue("no_matching_setting");
        ((EditBox) settings.getFocused()).setCursorPosition(3);
        settings.refreshFromGameSettings();
        if (!(settings.getFocused() instanceof EditBox refreshedSearch) || refreshedSearch.getCursorPosition() != 3
                || !refreshedSearch.getValue().equals("no_matching_setting") || !pending.equals(SettingsScreenTestAccess.changes(settings)))
            throw new AssertionError("Setting search lost focus, cursor, query, or hidden drafts");
        refreshedSearch.setValue(""); settings.clearFocus();
        for (int i = 0; i < 6; i++) {
            Button category = settings.children().stream().filter(child -> child instanceof Button b && b.getY() == 30 && b.getWidth() > 24)
                .map(Button.class::cast).findFirst().orElseThrow();
            click(settings, category); assertBounds(settings);
        }
        if (!pending.equals(SettingsScreenTestAccess.changes(settings))) throw new AssertionError("Category navigation discarded pending edits");
        settings.clearFocus(); settings.keyPressed(inventory());
        if (client.gui.screen() != back || !pending.equals(SetupDashboardModel.get().settingsDraft().changes()))
            throw new AssertionError("Returning to the dashboard lost the shared draft");
        var reopened = new SetupGameSettingsScreen(back);
        client.gui.setScreen(reopened); reopened.resize(width, height);
        if (!pending.equals(SettingsScreenTestAccess.changes(reopened))) throw new AssertionError("Reopening settings lost the shared draft");
        SetupDashboardModel.get().discard();
        if (!SettingsScreenTestAccess.empty(reopened)) throw new AssertionError("Discard did not clear the shared draft");
        reopened.onClose();
    }

    static Button button(Screen screen, String text) {
        return screen.children().stream().filter(child -> child instanceof Button b && b.getMessage().getString().equals(text))
            .map(Button.class::cast).findFirst().orElseThrow();
    }

    static void setGuiScale(Minecraft client, int scale) {
        client.options.guiScale().set(scale);
        client.resizeGui();
    }
    private static void click(Screen screen, AbstractWidget widget) {
        screen.mouseClicked(BookAndLetterClientGameTest.click(widget.getX() + widget.getWidth() / 2, widget.getY() + widget.getHeight() / 2), false);
    }
    private static KeyEvent inventory() { return new KeyEvent(InputConstants.KEY_E, 0, 0); }
    static KeyEvent escape() { return new KeyEvent(InputConstants.KEY_ESCAPE, 0, 0); }
}
