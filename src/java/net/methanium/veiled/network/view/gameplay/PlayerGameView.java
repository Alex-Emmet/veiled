package net.methanium.veiled.network.view.gameplay;

import net.methanium.veiled.game.session.state.*;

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

import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.resolution.PublicResolutionProgress;

public record PlayerGameView(
        UUID matchId,
        UUID selfId,
        MatchPhase phase,
        int round,
        long ticksRemaining,
        RolePublicView ownRole,
        List<String> ownWinConditions,
        boolean alive,
        boolean nightReady,
        int deadYesVotesRemaining,
        List<AbilityView> abilities,
        List<PendingPromptView> prompts,
        List<KnowledgeView> knowledge,
        List<BadTeamMemberView> badTeamMembers,
        List<PlayerPublicView> players,
        List<PublicActionView> publicActions,
        RosterConfigurationView publicRoster,
        PublicMatchParametersView publicParameters,
        PositionView requiredPosition,
        NominationView nomination,
        EarlyEndVoteView earlyEndVote,
        TableLayoutView tableLayout,
        MeetingPublicView meeting,
        PrivateVoteView vote,
        ClientTimingView clientTiming,
        GameResultView result,
        RolePrivateState roleState,
        List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations,
        boolean paused,
        List<net.methanium.veiled.game.history.action.PublicActionMarker> publicActionMarkers,
        PublicResolutionProgress progress
) {
    public PlayerGameView {
        java.util.Objects.requireNonNull(roleState);
        publicDeclarations = HistoryRows.freeze(publicDeclarations);
        publicActionMarkers = List.copyOf(publicActionMarkers);
        java.util.Objects.requireNonNull(progress);
    }
    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            int deadYesVotesRemaining, List<AbilityView> abilities, List<PendingPromptView> prompts,
            List<KnowledgeView> knowledge, List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players,
            List<PublicActionView> publicActions, RosterConfigurationView publicRoster, PublicMatchParametersView publicParameters,
            PositionView requiredPosition, NominationView nomination, EarlyEndVoteView earlyEndVote,
            TableLayoutView tableLayout, MeetingPublicView meeting, PrivateVoteView vote, ClientTimingView clientTiming,
            GameResultView result, RolePrivateState roleState,
            List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations, boolean paused) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players, publicActions, publicRoster,
            publicParameters, requiredPosition, nomination, earlyEndVote, tableLayout, meeting, vote, clientTiming, result,
            roleState, publicDeclarations, paused, PublicActionView.currentMarkers(publicActions, round), PublicResolutionProgress.READY);
    }

    public PlayerGameView withHistory(List<KnowledgeView> entries, List<PublicActionView> actions,
            List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> declarations) {
        return new PlayerGameView(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive,
            nightReady, deadYesVotesRemaining, abilities, prompts, entries, badTeamMembers, players, actions, publicRoster,
            publicParameters, requiredPosition, nomination, earlyEndVote, tableLayout, meeting, vote, clientTiming, result,
            roleState, declarations, paused, publicActionMarkers, progress);
    }

    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            int deadYesVotesRemaining, List<AbilityView> abilities, List<PendingPromptView> prompts,
            List<KnowledgeView> knowledge, List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players,
            List<PublicActionView> publicActions, RosterConfigurationView publicRoster, PublicMatchParametersView publicParameters,
            PositionView requiredPosition, NominationView nomination, EarlyEndVoteView earlyEndVote,
            TableLayoutView tableLayout, MeetingPublicView meeting, PrivateVoteView vote, ClientTimingView clientTiming,
            GameResultView result, List<String> privateHitmanTargetRoleIds, List<String> privateHitmanCompletedRoleIds,
            int privateHunterTrophies, List<net.methanium.veiled.game.knowledge.presentation.PublicDeclaration> publicDeclarations) {
        this(
            matchId,
            selfId,
            phase,
            round,
            ticksRemaining,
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
            publicActions,
            publicRoster,
            publicParameters,
            requiredPosition,
            nomination,
            earlyEndVote,
            tableLayout,
            meeting,
            vote,
            clientTiming,
            result,
            new net.methanium.veiled.network.view.gameplay.participant.RolePrivateState(privateHitmanTargetRoleIds, privateHitmanCompletedRoleIds, privateHunterTrophies, List.of(), List.of(), List.of(), List.of(), List.of(), List.of()),
            publicDeclarations,
            false);
    }
    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            int deadYesVotesRemaining, List<AbilityView> abilities,
            List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players,
            List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
            PositionView requiredPosition, NominationView nomination, EarlyEndVoteView earlyEndVote,
            TableLayoutView tableLayout, MeetingPublicView meeting, PrivateVoteView vote,
            ClientTimingView clientTiming, GameResultView result) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players,
            publicActions, publicRoster, new PublicMatchParametersView(), requiredPosition, nomination,
            earlyEndVote, tableLayout, meeting, vote, clientTiming, result, List.of(), List.of(), -1, List.of());
    }

    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions,
            boolean alive, boolean nightReady, int deadYesVotesRemaining,
            List<AbilityView> abilities, List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players, List<PublicActionView> publicActions,
            RosterConfigurationView publicRoster, PositionView requiredPosition,
            NominationView nomination, TableLayoutView tableLayout, MeetingPublicView meeting,
            PrivateVoteView vote, GameResultView result) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players,
            publicActions, publicRoster, new PublicMatchParametersView(), requiredPosition, nomination, EarlyEndVoteView.inactive(), tableLayout, meeting, vote,
            new ClientTimingView(net.methanium.veiled.config.model.VeiledTicks.seconds(3),
                net.methanium.veiled.config.model.VeiledTicks.seconds(1)), result, List.of(), List.of(), -1, List.of());
    }
}
