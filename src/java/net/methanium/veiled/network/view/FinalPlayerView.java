package net.methanium.veiled.network.view;

import java.util.UUID;

public record FinalPlayerView(UUID id, String name, String startingRoleId, String finalRoleId, boolean alive) {}
