package net.methanium.veiled.client.onboarding;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.setup.ClientBookReferenceState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.game.mechanics.ability.target.TargetSpec;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.network.view.gameplay.PlayerGameView;
import net.methanium.veiled.network.view.gameplay.participant.PrivateVoteView;
import net.methanium.veiled.network.view.gameplay.publicview.MeetingPublicView;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.network.view.gameplay.participant.NominationView;
import net.methanium.veiled.network.view.gameplay.publicview.TableLayoutView;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.RoomView;

@SuppressWarnings("UnstableApiUsage")
public final class OnboardingClientGameTest implements FabricClientGameTest {
    @Override public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && OnboardingTriggers.PROGRESS.loaded()
                && OnboardingTracks.generation() > 0 && ClientRoomState.view() != null
                && ClientBookReferenceState.viewForMatch(null) != null);
            context.runOnClient(client -> {
                client.gui.setScreen(null);
                ClientOnboarding.clear();
                var room = ClientRoomState.view();
                var reference = ClientBookReferenceState.viewForMatch(null);
                var role = reference.roles().stream().filter(candidate -> candidate.id().equals("chef")).findFirst().orElseThrow();
                var matchId = UUID.randomUUID();
                ClientRoomState.update(new RoomView(room.roomEpoch(), room.roomRevision() + 1, room.mode(),
                    RoomStage.MATCH_ACTIVE, PlayerSurface.ACTIVE_PARTICIPANT, room.capabilities(), room.configRevision(),
                    room.editorContextRevision(), room.rosterRevision(), room.publicRulesRevision(), room.players(), room.startStatus(),
                    matchId, null, room.waitingCycle(), room.selectionRevision()));
                ClientGameState.update(new PlayerGameView(matchId, client.player.getUUID(), MatchPhase.NIGHT_SELECTION,
                    1, 100, role, List.of(), true, false, 1, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(),
                    reference.baseRoster(), null, new NominationView(false, 0, TargetSpec.none(), List.of()),
                    new TableLayoutView(1, 0), new MeetingPublicView(MeetingState.DISCUSSION, null, List.of(), 0, 0),
                    PrivateVoteView.inactive(), null));
            });
            try {
                context.waitFor(client -> {
                    var runtime = ClientOnboarding.currentRuntime();
                    return runtime != null && "night.none".equals(runtime.lastPresented);
                });
            } catch (AssertionError timeout) {
                context.runOnClient(client -> {
                    var runtime = ClientOnboarding.currentRuntime();
                    var room = ClientRoomState.view();
                    throw new AssertionError("No night.none caption. Visible=" + OnboardingPolicy.visible(client)
                        + ", focused=" + client.getWindow().isFocused() + ", roomSurface=" + (room == null ? null : room.surface())
                        + ", viewPresent=" + (ClientGameState.view() != null)
                        + ", covered=" + OnboardingTriggers.PROGRESS.covered("night.none")
                        + ", active=" + (runtime == null ? null : runtime.active)
                        + ", lastPresented=" + (runtime == null ? null : runtime.lastPresented)
                        + ", layoutDeferred=" + (runtime == null ? null : runtime.layoutDeferred), timeout);
                });
            }
            context.runOnClient(client -> {
                ClientGameState.clear();
                ClientOnboarding.clear();
            });
        }
    }
}
