package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.status.StatusDefinition;

public record StatusRemoval(UUID source, UUID target, StatusDefinition status) {}
