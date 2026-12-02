package net.methanium.veiled.game.history.life;

import java.util.UUID;

public record RevivalRecord(int round, long tick, UUID source, UUID abilityInstanceId, String abilityId, UUID target) implements net.methanium.veiled.game.history.HistoryFact {}
