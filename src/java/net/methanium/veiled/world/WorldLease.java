package net.methanium.veiled.world;

import net.minecraft.server.level.ServerLevel;

public record WorldLease(String id, WorldPurpose purpose, ServerLevel level) {}
