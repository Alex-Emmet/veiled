package net.methanium.veiled.client.screen;

import java.util.Arrays;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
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
import net.minecraft.client.gui.components.AbstractWidget;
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
            RoomTestAccess.selectTab(root, "lobby.veiled.tab.roles");
            clickAndCheckDraft();
            SetupDashboardModel.get().discard();
            ClientUiRefresh.flush(client);
            root.tick();

            for (boolean snapshotFirst : new boolean[] {false, true}) {
                long nextRevision = room.configRevision() + 1;
                var request = new ApplySetupPayload(room.roomEpoch(), UUID.randomUUID(), room.configRevision(),
                    room.editorContextRevision(), room.rosterRevision(), SetupPatch.settings(List.of()));
                setPending(request);
                root.tick();
                check(Phase.WAITING_FOR_ACKNOWLEDGEMENT);
                ClientSetupOperations.receive(receipt(request, UUID.randomUUID(), nextRevision));
                check(Phase.WAITING_FOR_ACKNOWLEDGEMENT);
                if (!snapshotFirst) {
                    receiveAndTick(client, root, receipt(request, request.operationId(), nextRevision));
                    check(Phase.WAITING_FOR_SNAPSHOT);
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
                    check(Phase.WAITING_FOR_ACKNOWLEDGEMENT);
                    receiveAndTick(client, root, receipt(request, request.operationId(), nextRevision));
                }
                check(Phase.IDLE);
                clickAndCheckDraft();
                SetupDashboardModel.get().discard();
            }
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

    private static void receiveAndTick(Minecraft client, PrivateRoomScreen root, SetupApplyResultPayload result) {
        ClientSetupOperations.receive(result);
        ClientUiRefresh.flush(client);
        root.tick();
    }

    /** Counts stay editable while an earlier edit is being saved. */
    private static void clickAndCheckDraft() {
        var root = RoomNavigation.root();
        var model = SetupDashboardModel.get();
        var archetypes = RoleArchetype.values();
        int[] before = Arrays.stream(archetypes).mapToInt(model::count).toArray();
        var target = RoleArchetype.valueOf(model.rosterView().archetypes().getFirst().archetype());
        root.tick();
        RoomTestAccess.click(root, root.children().stream().filter(AbstractWidget.class::isInstance).map(AbstractWidget.class::cast)
            .filter(widget -> widget.getMessage().getString().equals(Component.translatable("screen.veiled.roster.increase",
                Component.translatable("archetype.veiled." + target.name().toLowerCase(java.util.Locale.ROOT))).getString())).findFirst().orElseThrow());
        for (var archetype : archetypes) {
            int expected = before[archetype.ordinal()] + (archetype == target ? 1 : 0);
            if (model.count(archetype) != expected) throw new AssertionError("Roster count click changed the wrong draft value");
        }
    }

    private static void check(Phase expected) {
        if (ClientSetupOperations.phase() != expected) throw new AssertionError("Setup operation did not reach " + expected);
        if (SetupDashboardModel.get().editBlockedReason() != null) throw new AssertionError("Saving blocked the next lobby edit during " + expected);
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
