package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.HandState;

public record PlayerGameView(
    UUID matchId,
    UUID selfId,
    MatchPhase phase,

    int round,
    long ticksRemaining,

    String ownRoleId,
    String ownRoleName,
    String ownRoleDescription,
    String ownTeam,
    String ownArchetype,
    int ownComplexity,
    int ownStability,
    int ownMimicry,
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

    ArchetypePresetView publicPreset,
    List<RoleGuideEntryView> roleGuide,

    PositionView requiredPosition,

    NominationView nomination,
    TableLayoutView tableLayout,
    MeetingPublicView meeting,
    PrivateVoteView vote,
    ClientTimingView clientTiming,
    GameResultView result
) {
    public PlayerGameView(UUID matchId, UUID selfId, MatchPhase phase, int round, long ticksRemaining,
            String ownRoleId, String ownRoleName, String ownRoleDescription, String ownTeam, String ownArchetype,
            int ownComplexity, int ownStability, int ownMimicry, List<String> ownWinConditions,
            boolean alive, boolean nightReady, boolean canNightReady, int deadYesVotesRemaining,
            List<AbilityView> abilities, List<PendingPromptView> prompts, List<KnowledgeView> knowledge,
            List<BadTeamMemberView> badTeamMembers, List<PlayerPublicView> players, List<PublicActionView> publicActions,
            ArchetypePresetView publicPreset, List<RoleGuideEntryView> roleGuide, PositionView requiredPosition,
            NominationView nomination, TableLayoutView tableLayout, MeetingPublicView meeting,
            PrivateVoteView vote, GameResultView result) {
        this(matchId, selfId, phase, round, ticksRemaining, ownRoleId, ownRoleName, ownRoleDescription,
            ownTeam, ownArchetype, ownComplexity, ownStability, ownMimicry, ownWinConditions, alive, nightReady,
            canNightReady, deadYesVotesRemaining, abilities, prompts, knowledge, badTeamMembers, players,
            publicActions, publicPreset, roleGuide, requiredPosition, nomination, tableLayout, meeting, vote,
            new ClientTimingView(net.methanium.veiled.config.VeiledTicks.seconds(1),
                net.methanium.veiled.config.VeiledTicks.seconds(2)), result);
    }
}
