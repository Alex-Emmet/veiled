package net.methanium.veiled.game.mechanics.meeting.board;

import java.util.UUID;

public record BoardQualificationBlock(UUID sourceActor, String sourceRoleId, String ruleId,
        UUID sourceAbilityInstanceId, String sourceAbilityId, String statusId, int statusAppliedRound) {}
