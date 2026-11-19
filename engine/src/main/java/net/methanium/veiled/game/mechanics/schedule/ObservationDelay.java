package net.methanium.veiled.game.mechanics.schedule;

import java.util.UUID;

public record ObservationDelay(UUID source, UUID recipient, int sourceRound) implements net.methanium.veiled.game.history.HistoryFact {}
