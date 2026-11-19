package net.methanium.veiled.game.history.role;

import java.util.UUID;

public record PlayerInitialState(UUID player, String username, int seat,
        RoleSnapshot actualRole, RoleSnapshot apparentRole) implements net.methanium.veiled.game.history.HistoryFact {}
