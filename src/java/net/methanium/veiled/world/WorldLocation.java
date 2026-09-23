package net.methanium.veiled.world;

import net.methanium.veiled.map.PositionRegion;
import net.minecraft.server.level.ServerLevel;

public record WorldLocation(ServerLevel level, PositionRegion position) {}
