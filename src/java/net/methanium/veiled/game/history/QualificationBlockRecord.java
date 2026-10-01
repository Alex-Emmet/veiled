package net.methanium.veiled.game.history;

import java.util.UUID;

public record QualificationBlockRecord(UUID sourceActor, String sourceRoleId, String ruleId,
        UUID sourceAbilityInstanceId, String sourceAbilityId, String statusId, int statusAppliedRound) {}
