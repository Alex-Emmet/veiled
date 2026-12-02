package net.methanium.veiled.game.mechanics.meeting;

import java.util.UUID;

public record EarlyEndVote(UUID caller, long endTick) {}
