package net.methanium.veiled.game.history.life;

import java.util.UUID;

public record LethalReplacementRecord(int round, UUID source, String sourceRoleId, String abilityId,
        UUID originalVictim, String replacementType) implements net.methanium.veiled.game.history.HistoryFact {}
