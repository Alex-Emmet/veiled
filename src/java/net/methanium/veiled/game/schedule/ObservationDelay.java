package net.methanium.veiled.game.schedule;

import java.util.UUID;

public record ObservationDelay(UUID source, UUID recipient, int sourceRound) {}
