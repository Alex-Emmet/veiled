package net.methanium.veiled.client.screen;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.client.screen.book.workspace.BookAndLetterClientGameTest;
import net.methanium.veiled.client.screen.setup.dashboard.SetupDashboardModel;
import net.methanium.veiled.client.screen.setup.room.PrivateRoomScreen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;
import net.methanium.veiled.client.screen.setup.room.RoomTestAccess;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.session.ClientUiRefresh;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.setup.ClientSetupOperations;
import net.methanium.veiled.client.setup.ClientSetupOperations.Phase;
import net.methanium.veiled.client.setup.ClientSetupSnapshotState;
import net.methanium.veiled.game.content.role.definition.RoleArchetype;
import net.methanium.veiled.network.payload.setup.snapshot.ApplySetupPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupApplyResultPayload;
import net.methanium.veiled.network.payload.setup.snapshot.SetupPatch;
import net.methanium.veiled.network.payload.setup.snapshot.SetupSnapshotPayload;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.network.view.setup.room.SetupCapabilities;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.components.Button;
import net.minecraft.network.chat.Component;

final class RosterCounterClientScenario {
    private RosterCounterClientScenario() {}

    static void run(Minecraft client) {
        var previous = Objects.requireNonNull(ClientRoomState.view());
        var snapshot = Objects.requireNonNull(ClientSetupSnapshotState.current());
        try {
            var owner = new SetupCapabilities(true, true, true, true);
            var room = MatchSetupClientGameTest.privateProjection(previous, previous.roomRevision() + 1, owner,
                RoomStage.WAITING, PlayerSurface.PRIVATE_ROOM, previous.players());
            MatchSetupClientGameTest.acceptNavigation(room);
            var root = RoomNavigation.root();
            root.resize(854, 480);
            RoomTestAccess.selectSection(root, "screen.veiled.dashboard.roles");
            var increment = MatchSetupClientGameTest.button(root, "+");
            clickAndCheckDraft(increment);
            SetupDashboardModel.get().discard();
            ClientUiRefresh.flush(client);
            root.tick();

            for (boolean snapshotFirst : new boolean[] {false, true}) {
                long nextRevision = room.configRevision() + 1;
                var request = new ApplySetupPayload(room.roomEpoch(), UUID.randomUUID(), room.configRevision(),
                    room.editorContextRevision(), room.rosterRevision(), SetupPatch.settings(List.of()));
                setPending(request);
                root.tick();
                check(increment, Phase.WAITING_FOR_ACKNOWLEDGEMENT, false);
                ClientSetupOperations.receive(receipt(request, UUID.randomUUID(), nextRevision));
                check(increment, Phase.WAITING_FOR_ACKNOWLEDGEMENT, false);
                if (!snapshotFirst) {
                    receiveAndTick(client, root, receipt(request, request.operationId(), nextRevision));
                    check(increment, Phase.WAITING_FOR_SNAPSHOT, false);
                }
                room = new RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(), room.stage(), room.surface(),
                    room.capabilities(), nextRevision, room.editorContextRevision(), room.rosterRevision(), room.publicRulesRevision(),
                    room.players(), room.startStatus(), room.matchId(), room.resultMatchId(), room.waitingCycle(), room.selectionRevision());
                MatchSetupClientGameTest.acceptNavigation(room);
                var last = ClientSetupSnapshotState.current();
                var projected = new SetupSnapshotPayload(last.roomEpoch(), nextRevision, room.editorContextRevision(),
                    room.rosterRevision(), last.requestId(), last.revision() + 1, last.matchSetup(), last.rosterSetup(),
                    last.gameSettings(), last.matchPresets(), last.matchPresetLoadFailed());
                if (ClientSetupSnapshotState.accept(projected) != ClientSetupSnapshotState.Acceptance.INSTALLED) throw new AssertionError("Setup snapshot was rejected");
                root.tick();
                if (snapshotFirst) {
                    check(increment, Phase.WAITING_FOR_ACKNOWLEDGEMENT, false);
                    receiveAndTick(client, root, receipt(request, request.operationId(), nextRevision));
                }
                check(increment, Phase.IDLE, true);
                clickAndCheckDraft(increment);
                SetupDashboardModel.get().discard();
            }
            checkScrolledCounter(root);
        } finally {
            ClientSetupOperations.clear();
            RoomNavigation.beginDisconnect();
            client.gui.setScreen(null);
            RoomNavigation.clear();
            ClientRoomState.clear();
            ClientRoomState.update(previous);
            ClientRoomSession.accept(previous);
            ClientSetupSnapshotState.clear();
            ClientSetupSnapshotState.accept(snapshot);
        }
    }

    static void checkLobbyEscape(PrivateRoomScreen root) {
        root.keyPressed(MatchSetupClientGameTest.escape());
        if (Minecraft.getInstance().gui.screen() != root || root.children().stream().anyMatch(child -> child instanceof Button button
                && button.getMessage().getString().equals(Component.translatable("options.sounds").getString())))
            throw new AssertionError("Escape left the Lobby route");
        var options = MatchSetupClientGameTest.button(root, Component.translatable("options.title").getString());
        root.mouseClicked(BookAndLetterClientGameTest.click(options.getX() + 2, options.getY() + 2), false);
    }

    private static void receiveAndTick(Minecraft client, PrivateRoomScreen root, SetupApplyResultPayload result) {
        ClientSetupOperations.receive(result);
        ClientUiRefresh.flush(client);
        root.tick();
    }

    private static void checkScrolledCounter(PrivateRoomScreen root) {
        root.resize(320, 240);
        var body = RoomTestAccess.body(root);
        if (!root.mouseScrolled(body.left() + 8, body.top() + 8, 0, -1))
            throw new AssertionError("The narrow Roles page did not scroll");
        var remaining = root.children().stream().filter(child -> child instanceof Button button
            && button.getMessage().getString().equals("+")).map(Button.class::cast).toList();
        if (remaining.getFirst().visible || !remaining.get(2).visible)
            throw new AssertionError("Scrolled role counter visibility did not match the body");
        var model = SetupDashboardModel.get();
        var target = RoleArchetype.valueOf(model.rosterView().archetypes().get(2).archetype());
        int before = model.count(target);
        var counter = remaining.get(2);
        var event = BookAndLetterClientGameTest.click(counter.getX() + 4, counter.getY() + 4);
        root.mouseClicked(event, false);
        root.mouseReleased(event);
        if (model.count(target) != before + 1) throw new AssertionError("Scrolled roster counter did not update the draft");
        model.discard();
    }

    private static void clickAndCheckDraft(Button increment) {
        var root = RoomNavigation.root();
        var model = SetupDashboardModel.get();
        var archetypes = RoleArchetype.values();
        int[] before = Arrays.stream(archetypes).mapToInt(model::count).toArray();
        var target = RoleArchetype.valueOf(model.rosterView().archetypes().getFirst().archetype());
        var event = BookAndLetterClientGameTest.click(increment.getX() + increment.getWidth() / 2,
            increment.getY() + increment.getHeight() / 2);
        root.mouseClicked(event, false);
        root.mouseReleased(event);
        for (var archetype : archetypes) {
            int expected = before[archetype.ordinal()] + (archetype == target ? 1 : 0);
            if (model.count(archetype) != expected) throw new AssertionError("Roster count click changed the wrong draft value");
        }
    }

    private static void check(Button increment, Phase expectedPhase, boolean active) {
        if (ClientSetupOperations.phase() != expectedPhase || increment.active != active)
            throw new AssertionError("Roster counter availability did not match " + expectedPhase);
    }

    private static SetupApplyResultPayload receipt(ApplySetupPayload request, UUID operation, long revision) {
        return new SetupApplyResultPayload(request.roomEpoch(), operation, SetupApplyResultPayload.Status.APPLIED, revision, "");
    }

    private static void setPending(ApplySetupPayload request) {
        try {
            var pending = ClientSetupOperations.class.getDeclaredField("pending");
            pending.setAccessible(true);
            pending.set(null, request);
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError(failure);
        }
    }
}
