package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

public record PrivatePlayerView(UUID matchId, long revision, long publicRevision, long sampledTick, UUID viewerId,
        RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
        int deadYesVotesRemaining, List<AbilityView> abilities, List<PendingPromptView> prompts,
        List<KnowledgeView> knowledge, List<BadTeamMemberView> badTeamMembers, PositionView requiredPosition,
        NominationView nomination, EarlyEndVoteView earlyEndVote, PrivateVoteView vote,
        List<String> privateHitmanTargetRoleIds, List<String> privateHitmanCompletedRoleIds, int privateHunterTrophies,
        List<UUID> privatePlaguePlayers, List<UUID> privateHostessNeighbours,
        List<UUID> privateAdderPoisonPlayers, List<UUID> privateAdderKillPlayers,
        List<LunaticDecisionView> observedLunaticDecisions, List<UUID> knownLunaticPlayers, NightResponseView nightResponse) {
    public PrivatePlayerView {
        if (revision < 0 || publicRevision < 0) throw new IllegalArgumentException("Negative private revision");
        ownWinConditions = List.copyOf(ownWinConditions);
        abilities = List.copyOf(abilities);
        prompts = List.copyOf(prompts);
        knowledge = List.copyOf(knowledge);
        badTeamMembers = List.copyOf(badTeamMembers);
        privateHitmanTargetRoleIds = List.copyOf(privateHitmanTargetRoleIds);
        privateHitmanCompletedRoleIds = List.copyOf(privateHitmanCompletedRoleIds);
        privatePlaguePlayers = List.copyOf(privatePlaguePlayers);
        privateHostessNeighbours = List.copyOf(privateHostessNeighbours);
        privateAdderPoisonPlayers = List.copyOf(privateAdderPoisonPlayers);
        privateAdderKillPlayers = List.copyOf(privateAdderKillPlayers);
        observedLunaticDecisions = List.copyOf(observedLunaticDecisions);
        knownLunaticPlayers = List.copyOf(knownLunaticPlayers);
    }

    public PlayerGameView combine(PublicMatchView shared) {
        if (!matchId.equals(shared.matchId()) || publicRevision != shared.revision()) {
            throw new IllegalArgumentException("Snapshots belong to different public revisions");
        }
        var players = shared.players().stream().map(player -> player.id().equals(viewerId)
            ? new PlayerPublicView(player.id(), player.name(), alive, player.handState(), player.seatIndex()) : player).toList();
        long elapsed = Math.max(0, sampledTick - shared.sampledTick());
        long remaining = shared.ticksRemaining() < 0 ? shared.ticksRemaining() : Math.max(0, shared.ticksRemaining() - elapsed);
        var meeting = shared.meeting();
        if (meeting.state() == net.methanium.veiled.game.meeting.MeetingState.DISCUSSION) {
            meeting = new MeetingPublicView(meeting.state(), meeting.currentNominee(), meeting.boardOccupants(),
                Math.max(0, meeting.meetingRemainingTicks() - elapsed), meeting.nominationEndTick());
        }
        return new PlayerGameView(matchId, viewerId, shared.phase(), shared.round(), remaining, ownRole,
            ownWinConditions, alive, nightReady, deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers,
            players, shared.publicActions(), shared.publicRoster(), shared.publicParameters(), requiredPosition, nomination,
            earlyEndVote, shared.tableLayout(), meeting, vote, shared.clientTiming(), shared.result(),
            privateHitmanTargetRoleIds, privateHitmanCompletedRoleIds, privateHunterTrophies, shared.publicDeclarations(),
            privatePlaguePlayers, privateHostessNeighbours, privateAdderPoisonPlayers, privateAdderKillPlayers,
            observedLunaticDecisions, knownLunaticPlayers, nightResponse, shared.paused());
    }
}
