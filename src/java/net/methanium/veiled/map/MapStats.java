package net.methanium.veiled.map;

import net.methanium.veiled.world.WorldState;

public record MapStats(int playerSlots, int executionSlots, long revision, String worldTemplateId, WorldState worldState) {}
