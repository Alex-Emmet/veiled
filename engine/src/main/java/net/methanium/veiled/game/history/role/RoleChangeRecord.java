package net.methanium.veiled.game.history.role;

import java.util.UUID;

public record RoleChangeRecord(int round, UUID player, String previousRole, String newRole) implements net.methanium.veiled.game.history.HistoryFact {}
