package net.methanium.veiled.world;

import net.methanium.veiled.map.PositionRegion;

public record VeiledWorldConfig(String lobbyLevelId, PositionRegion lobbySpawn, String newMapStemId) {}
