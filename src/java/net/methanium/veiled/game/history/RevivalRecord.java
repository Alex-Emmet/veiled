package net.methanium.veiled.game.history;

import java.util.UUID;

public record RevivalRecord(int round, long tick, UUID source, UUID abilityInstanceId, String abilityId, UUID target) {}
