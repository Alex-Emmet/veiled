package net.methanium.veiled.map.model;

import net.methanium.veiled.infrastructure.world.WorldState;

public record MapStats(int playerSlots, int executionSlots, long revision, String worldTemplateId, WorldState worldState) {}
