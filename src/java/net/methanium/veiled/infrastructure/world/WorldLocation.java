package net.methanium.veiled.infrastructure.world;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public record WorldLocation(ServerLevel level, PositionRegion position) {}
