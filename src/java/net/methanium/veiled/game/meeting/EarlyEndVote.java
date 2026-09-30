package net.methanium.veiled.game.meeting;

import java.util.UUID;

public record EarlyEndVote(UUID caller, long endTick) {}
