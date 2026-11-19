package net.methanium.veiled.game.history.role;

import java.util.UUID;

public record PlayerFinalState(UUID player, boolean alive, RoleSnapshot actualRole) implements net.methanium.veiled.game.history.HistoryFact {}
