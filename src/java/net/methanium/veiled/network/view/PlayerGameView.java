package net.methanium.veiled.network.view;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.config.ArchetypePreset;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.meeting.HandState;

public record PlayerGameView(
    UUID selfId,
    MatchPhase phase,

    int round,
    long ticksRemaining,

    String ownRoleId,
    String ownRoleName,
    String ownTeam,
    String ownArchetype,

    boolean alive,
    boolean nightReady,

    int deadYesVotesRemaining,

    List<AbilityView> abilities,
    List<KnowledgeView> knowledge,
    List<PlayerPublicView> players,

    ArchetypePresetView publicPreset,
    List<RolePublicView> possibleRoles,

    PositionView requiredPosition,

    MeetingPublicView meeting,
    PrivateVoteView vote
) {}
