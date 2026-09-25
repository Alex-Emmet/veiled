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
    boolean nightComplete,

    int deadYesVotesRemaining,

    List<AbilityView> abilities,
    List<PendingPromptView> prompts,
    List<KnowledgeView> knowledge,
    List<PlayerPublicView> players,
    List<PublicActionView> publicActions,

    ArchetypePresetView publicPreset,
<<<<<<< HEAD
    List<RolePublicView> possibleRoles,
=======
>>>>>>> 74996015f896eff36e5c3dc0d71f9f6f9a01ffac
    List<RoleGuideEntryView> roleGuide,

    PositionView requiredPosition,

    TableLayoutView tableLayout,
    MeetingPublicView meeting,
    PrivateVoteView vote,
    GameResultView result
) {}
