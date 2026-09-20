package net.methanium.veiled.game.history;

import java.util.UUID;

public record RoleChangeRecord(int round, UUID player, String previousRole, String newRole) {}
