package net.methanium.veiled.game.history;

import java.util.UUID;

public record LethalReplacementRecord(int round, UUID source, String sourceRoleId, String abilityId,
        UUID originalVictim, String replacementType) {}
