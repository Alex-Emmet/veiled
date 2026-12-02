package net.methanium.veiled.game.history.action;

import net.methanium.veiled.game.participant.admin.AdminActor;
import net.methanium.veiled.game.participant.admin.AdminDecisionRef;
import net.methanium.veiled.game.mechanics.ability.target.AbilityTarget;

public record AdminDecisionAccepted(AdminActor administrator, AdminDecisionRef decision,
    AbilityDecisionRecord.DecisionKind kind, AbilityTarget target) implements net.methanium.veiled.game.history.HistoryFact {}
