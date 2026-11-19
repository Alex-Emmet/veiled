package net.methanium.veiled.game.history.life;

import java.util.UUID;

public record NightStatusApplicationRecord(int round, long tick, UUID actor,
        UUID abilityInstanceId, String abilityId, UUID target, String statusId) implements net.methanium.veiled.game.history.HistoryFact {}
