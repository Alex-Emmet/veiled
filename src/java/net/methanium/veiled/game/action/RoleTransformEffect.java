package net.methanium.veiled.game.action;

import java.util.UUID;

public record RoleTransformEffect(UUID source, UUID target, String newRoleId) {}
