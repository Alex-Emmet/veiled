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
            try {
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
                checkOwnerPrivateNavigation(client);
                checkContextualRoomNavigation(client);
                checkRulesEditorState(client);
                checkPrivateRoomNavigation(client);
                checkRoomViewport();
                checkConnectionOwnership(client);
                client.gui.setScreen(null);
            });
            } finally {
                context.runOnClient(client -> SetupDashboardModel.clear());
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

    private static RoomView privateProjection(RoomView base, long revision, SetupCapabilities capabilities,
            RoomStage stage, PlayerSurface surface, List<RoomPlayerView> players) {
        return new RoomView(base.roomEpoch(), revision, WaitingMode.PRIVATE_ROOM, stage, surface, capabilities,
            base.configRevision(), base.editorContextRevision(), base.rosterRevision(), base.publicRulesRevision(),
            players, base.startStatus(), null, base.resultMatchId(), base.waitingCycle(), base.selectionRevision());
    }

    private static void acceptNavigation(RoomView view) {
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
                net.methanium.veiled.server.JoinState.values()[0], true, false, false, true));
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
            var release = new net.methanium.veiled.hosting.catalogue.MapRelease("a".repeat(64), "Fixture", "", 4,
                new net.methanium.veiled.hosting.catalogue.InstalledMapSelection("a".repeat(64), "fixture", 1, "fixture", 1), 100,
                net.methanium.veiled.hosting.HostCompatibility.current(List.of("minecraft:overworld")), null);
            var launch = new net.methanium.veiled.hosting.HostLaunchRequest(java.util.UUID.randomUUID(),
                net.methanium.veiled.hosting.HostLaunchRequest.LaunchMode.HOST_SELECTED, release,
                net.methanium.veiled.hosting.HostLaunchRequest.OverridePolicy.PRESERVE);
            var host = new net.methanium.veiled.client.hosting.HostController(launch,
                net.methanium.veiled.hosting.protocol.SharingMode.LAN_ONLY,
                net.methanium.veiled.hosting.protocol.AdmissionPolicy.values()[0], dashboard);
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
            var layout = RoomLayout.measure(320, 240);
            if (layout.header().bottom() != layout.navigation().top() || layout.navigation().bottom() != layout.body().top()
                    || layout.body().bottom() != layout.status().top() || layout.actions().bottom() != layout.voice().top())
                throw new AssertionError("Room regions overlap or leave gaps");
            click(root, button(root, Component.translatable("screen.veiled.dashboard.map").getString()));
            if (client.gui.screen() != root || button(root, Component.translatable("screen.veiled.dashboard.browse_cartography").getString()) == null)
                throw new AssertionError("Map navigation did not retain the room shell");
            click(root, button(root, Component.translatable("screen.veiled.dashboard.players").getString()));
            if (client.gui.screen() != root) throw new AssertionError("Lobby navigation left the room shell");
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

    private static void checkContextualRoomNavigation(Minecraft client) {
        var previous = java.util.Objects.requireNonNull(ClientRoomState.view());
        try {
            var view = privateProjection(previous, previous.roomRevision() + 1, new SetupCapabilities(true, true, true, true),
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, previous.players());
            acceptNavigation(view);
            var root = RoomNavigation.root();
            click(root, button(root, Component.translatable("screen.veiled.dashboard.rules").getString()));
            var editor = findSettingsEditor(root);
            if (editor == null || !root.ownsEditor(editor)) throw new AssertionError("Rules editor is not embedded in the room");
            RoomNavigation.openTerm(editor, "fixture");
            if (!(client.gui.screen() instanceof LocalBookAndLetterScreen reference) || !RoomNavigation.permitted(reference))
                throw new AssertionError("Embedded editor could not open a glossary reference");
            reference.onClose();
            if (client.gui.screen() != root || !root.ownsEditor(editor)) throw new AssertionError("Glossary Back lost its editor");
            RoomNavigation.openTerm(editor, "fixture");
            if (!(client.gui.screen() instanceof LocalBookAndLetterScreen book)) throw new AssertionError("Glossary did not reopen");
            RoomNavigation.shortcut(inventory());
            if (client.gui.screen() != root || !root.ownsEditor(editor)) throw new AssertionError("Book shortcut lost its editor");
            RoomNavigation.openTerm(editor, "fixture");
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
            click(root, button(root, Component.translatable("screen.veiled.dashboard.rules").getString()));
            var editor = java.util.Objects.requireNonNull(findSettingsEditor(root));
            var search = editor.children().stream().filter(child -> child instanceof EditBox box && box.getY() == 56)
                .map(EditBox.class::cast).findFirst().orElseThrow();
            var body = RoomLayout.measure(root.width, root.height).body();
            root.mouseClicked(BookAndLetterClientGameTest.click(body.left() + search.getX() + 2,
                body.top() + search.getY() + 2), false);
            search.setValue("timing");
            search.setCursorPosition(2);
            search.setHighlightPos(5);
            var updated = privateProjection(view, view.roomRevision() + 1, owner,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, view.players());
            acceptNavigation(updated);
            root.tick();
            if (findSettingsEditor(root) != editor || editor.getFocused() != search || search.getCursorPosition() != 2
                    || !search.getHighlighted().equals("min"))
                throw new AssertionError("Room update lost rules search focus or selection");
            assertBounds(root);
            click(root, button(root, Component.translatable("screen.veiled.dashboard.players").getString()));
            click(root, button(root, Component.translatable("screen.veiled.dashboard.rules").getString()));
            if (findSettingsEditor(root) != editor || editor.getFocused() != search || search.getCursorPosition() != 2
                    || !search.getHighlighted().equals("min"))
                throw new AssertionError("Switching sections lost rules search focus or selection");
            assertBounds(root);
        } finally {
            RoomNavigation.beginDisconnect(); client.gui.setScreen(null); RoomNavigation.clear();
            ClientRoomState.clear(); ClientRoomState.update(previous); ClientRoomSession.accept(previous);
        }
    }

    private static SetupGameSettingsScreen findSettingsEditor(net.minecraft.client.gui.components.events.ContainerEventHandler container) {
        for (var child : container.children()) {
            if (child instanceof SetupGameSettingsScreen editor) return editor;
            if (child instanceof net.minecraft.client.gui.components.events.ContainerEventHandler nested) {
                var editor = findSettingsEditor(nested);
                if (editor != null) return editor;
            }
        }
        return null;
    }

    private static void checkRoomViewport() {
        class Panel extends ReferencePanel {
            double pressedX, pressedY, releasedX, releasedY;
            Panel() { super(Component.empty()); }
            @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
                pressedX = event.x(); pressedY = event.y(); return true;
            }
            @Override public boolean mouseReleased(net.minecraft.client.input.MouseButtonEvent event) {
                releasedX = event.x(); releasedY = event.y(); return true;
            }
        }
        var panel = new Panel();
        panel.init(100, 80);
        var viewport = new RoomPanelViewport(new UiRect(20, 30, 120, 110), panel);
        viewport.init(200, 160);
        if (!viewport.mouseClicked(BookAndLetterClientGameTest.click(25, 36), false)
                || panel.pressedX != 5 || panel.pressedY != 6)
            throw new AssertionError("Viewport did not translate the press");
        if (!viewport.mouseReleased(BookAndLetterClientGameTest.click(150, 130))
                || panel.releasedX != 130 || panel.releasedY != 100)
            throw new AssertionError("Viewport lost the release outside its bounds");
        if (viewport.mouseClicked(BookAndLetterClientGameTest.click(19, 36), false))
            throw new AssertionError("Viewport accepted a press outside its bounds");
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
