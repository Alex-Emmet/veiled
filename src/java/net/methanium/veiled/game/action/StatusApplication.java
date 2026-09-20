package net.methanium.veiled.game.action;

import java.util.UUID;

import net.methanium.veiled.game.status.StatusDefinition;

public record StatusApplication(
    UUID source,
    UUID target,
    StatusDefinition status,
    int duration
) {}
