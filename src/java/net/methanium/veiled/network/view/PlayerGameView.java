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
    boolean canNightReady,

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
    GameResultView result
) {
    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions, boolean alive, boolean nightReady,
            boolean canNightReady, int deadYesVotesRemaining, List<AbilityView> abilities,
            List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players,
            List<PublicActionView> publicActions, RosterConfigurationView publicRoster,
            PositionView requiredPosition, NominationView nomination, EarlyEndVoteView earlyEndVote,
            TableLayoutView tableLayout, MeetingPublicView meeting, PrivateVoteView vote,
            ClientTimingView clientTiming, GameResultView result) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            canNightReady, deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players,
            publicActions, publicRoster, new PublicMatchParametersView(1), requiredPosition, nomination,
            earlyEndVote, tableLayout, meeting, vote, clientTiming, result);
    }

    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            RolePublicView ownRole, List<String> ownWinConditions,
            boolean alive, boolean nightReady, boolean canNightReady, int deadYesVotesRemaining,
            List<AbilityView> abilities, List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players, List<PublicActionView> publicActions,
            RosterConfigurationView publicRoster, PositionView requiredPosition,
            NominationView nomination, TableLayoutView tableLayout, MeetingPublicView meeting,
            PrivateVoteView vote, GameResultView result) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRole, ownWinConditions, alive, nightReady,
            canNightReady, deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players,
            publicActions, publicRoster, new PublicMatchParametersView(1), requiredPosition, nomination, EarlyEndVoteView.inactive(), tableLayout, meeting, vote,
            new ClientTimingView(net.methanium.veiled.config.VeiledTicks.seconds(1),
                net.methanium.veiled.config.VeiledTicks.seconds(2)), result);
    }
}
