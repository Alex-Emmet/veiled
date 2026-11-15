package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.MatchPhase;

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
    List<String> privateHitmanTargetRoleIds,
    List<String> privateHitmanCompletedRoleIds,
    int privateHunterTrophies,
    List<net.methanium.veiled.game.presentation.PublicDeclaration> publicDeclarations,
    List<UUID> privatePlaguePlayers,
    List<UUID> privateHostessNeighbours,
    List<UUID> privateAdderPoisonPlayers,
    List<UUID> privateAdderKillPlayers,
    List<LunaticDecisionView> observedLunaticDecisions,
    List<UUID> knownLunaticPlayers,
    NightResponseView nightResponse,
    boolean paused
) {
    public PlayerGameView {
        publicDeclarations = List.copyOf(publicDeclarations);
        privateHitmanTargetRoleIds = List.copyOf(privateHitmanTargetRoleIds);
        privateHitmanCompletedRoleIds = List.copyOf(privateHitmanCompletedRoleIds);
        privatePlaguePlayers = List.copyOf(privatePlaguePlayers);
        privateHostessNeighbours = List.copyOf(privateHostessNeighbours);
        privateAdderPoisonPlayers = List.copyOf(privateAdderPoisonPlayers);
        privateAdderKillPlayers = List.copyOf(privateAdderKillPlayers);
        observedLunaticDecisions = List.copyOf(observedLunaticDecisions);
        knownLunaticPlayers = List.copyOf(knownLunaticPlayers);
    }
    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            int deadYesVotesRemaining, List<AbilityView> abilities, List<PendingPromptView> prompts,
            List<KnowledgeView> knowledge, List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players,
            List<PublicActionView> publicActions, RosterConfigurationView publicRoster, PublicMatchParametersView publicParameters,
            PositionView requiredPosition, NominationView nomination, EarlyEndVoteView earlyEndVote,
            TableLayoutView tableLayout, MeetingPublicView meeting, PrivateVoteView vote, ClientTimingView clientTiming,
            GameResultView result, List<String> privateHitmanTargetRoleIds, List<String> privateHitmanCompletedRoleIds,
            int privateHunterTrophies, List<net.methanium.veiled.game.presentation.PublicDeclaration> publicDeclarations) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players, publicActions,
            publicRoster, publicParameters, requiredPosition, nomination, earlyEndVote, tableLayout, meeting, vote,
            clientTiming, result, privateHitmanTargetRoleIds, privateHitmanCompletedRoleIds, privateHunterTrophies,
            publicDeclarations, List.of(), List.of(), List.of(), List.of(), List.of(), List.of(), NightResponseView.NONE, false);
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
            new ClientTimingView(net.methanium.veiled.config.VeiledTicks.seconds(3),
                net.methanium.veiled.config.VeiledTicks.seconds(1)), result, List.of(), List.of(), -1, List.of());
    }
}
