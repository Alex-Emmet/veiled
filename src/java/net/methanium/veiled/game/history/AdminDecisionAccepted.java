package net.methanium.veiled.game.history;

import net.methanium.veiled.game.admin.AdminActor;
import net.methanium.veiled.game.admin.AdminDecisionRef;
import net.methanium.veiled.game.ability.AbilityTarget;

public record AdminDecisionAccepted(AdminActor administrator, AdminDecisionRef decision,
    AbilityDecisionRecord.DecisionKind kind, AbilityTarget target) {}
