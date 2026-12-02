package net.methanium.veiled.game.history.meeting;

import java.util.UUID;

public record QualificationBlockRecord(UUID sourceActor, String sourceRoleId, String ruleId,
        UUID sourceAbilityInstanceId, String sourceAbilityId, String statusId, int statusAppliedRound) implements net.methanium.veiled.game.history.HistoryFact {}
