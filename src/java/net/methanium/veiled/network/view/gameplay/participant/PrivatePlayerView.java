package net.methanium.veiled.network.view.gameplay.participant;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.List;
import net.methanium.veiled.network.history.HistoryRows;
import java.util.UUID;
import net.methanium.veiled.network.history.HistoryHead;

public record PrivatePlayerView(
        UUID matchId,
        long revision,
        long publicRevision,
        long sampledTick,
        UUID viewerId,
        RolePublicView ownRole,
        List<String> ownWinConditions,
        boolean alive,
        boolean nightReady,
        int deadYesVotesRemaining,
        List<AbilityView> abilities,
        List<PendingPromptView> prompts,
        List<KnowledgeView> knowledge,
        List<BadTeamMemberView> badTeamMembers,
        PositionView requiredPosition,
        NominationView nomination,
        EarlyEndVoteView earlyEndVote,
        PrivateVoteView vote,
        RolePrivateState roleState,
        HistoryHead knowledgeHead
) {
    public PrivatePlayerView {
        java.util.Objects.requireNonNull(roleState);
        if (revision < 0 || publicRevision < 0) throw new IllegalArgumentException("Negative private revision");
        ownWinConditions = List.copyOf(ownWinConditions);
        abilities = List.copyOf(abilities);
        prompts = List.copyOf(prompts);
        knowledge = HistoryRows.freeze(knowledge);
        badTeamMembers = List.copyOf(badTeamMembers);
    }

    public PrivatePlayerView(UUID matchId, long revision, long publicRevision, long sampledTick, UUID viewerId,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            int deadYesVotesRemaining, List<AbilityView> abilities, List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, PositionView requiredPosition, NominationView nomination,
            EarlyEndVoteView earlyEndVote, PrivateVoteView vote, RolePrivateState roleState) {
        this(matchId, revision, publicRevision, sampledTick, viewerId, ownRole, ownWinConditions, alive, nightReady,
            deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, requiredPosition, nomination,
            earlyEndVote, vote, roleState, null);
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
        if (meeting.state() == net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION) {
            meeting = new MeetingPublicView(meeting.state(), meeting.currentNominee(), meeting.boardOccupants(),
                Math.max(0, meeting.meetingRemainingTicks() - elapsed), meeting.nominationEndTick());
        }
        return new PlayerGameView(
            matchId,
            viewerId,
            shared.phase(),
            shared.round(),
            remaining,
            ownRole,
            ownWinConditions,
            alive,
            nightReady,
            deadYesVotesRemaining,
            abilities,
            prompts,
            knowledge,
            badTeamMembers,
            players,
            shared.publicActions(),
            shared.publicRoster(),
            shared.publicParameters(),
            requiredPosition,
            nomination,
            earlyEndVote,
            shared.tableLayout(),
            meeting,
            vote,
            shared.clientTiming(),
            shared.result(),
            roleState,
            shared.publicDeclarations(),
            shared.paused(), shared.publicActionMarkers(), shared.progress());
    }
}
