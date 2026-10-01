package net.methanium.veiled.game.meeting;

import java.util.UUID;

public record BoardQualificationBlock(UUID sourceActor, String sourceRoleId, String ruleId,
        UUID sourceAbilityInstanceId, String sourceAbilityId, String statusId, int statusAppliedRound) {}
