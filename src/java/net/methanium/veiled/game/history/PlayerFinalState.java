package net.methanium.veiled.game.history;

import java.util.UUID;

public record PlayerFinalState(UUID player, boolean alive, RoleSnapshot actualRole) {}
