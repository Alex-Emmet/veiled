package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.mechanics.death.model.*;

import net.methanium.veiled.game.history.action.ActionExecutionId;

import java.util.UUID;
import net.methanium.veiled.game.mechanics.death.model.AttackKind;

/** A final living recipient reached before protection or immunity is applied. */
public record AttackReception(int round, UUID source, UUID recipient, String abilityId, AttackKind kind,
        ActionExecutionId executionId) implements net.methanium.veiled.game.history.HistoryFact {}
