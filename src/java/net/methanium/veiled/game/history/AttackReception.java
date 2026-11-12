package net.methanium.veiled.game.history;

import java.util.UUID;
import net.methanium.veiled.game.death.AttackKind;

/** A final living recipient reached before protection or immunity is applied. */
public record AttackReception(int round, UUID source, UUID recipient, String abilityId, AttackKind kind,
        ActionExecutionId executionId) {}
