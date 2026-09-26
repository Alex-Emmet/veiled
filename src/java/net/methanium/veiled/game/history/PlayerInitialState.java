package net.methanium.veiled.game.history;

import java.util.UUID;

public record PlayerInitialState(UUID player, String username, int seat,
        RoleSnapshot actualRole, RoleSnapshot apparentRole) {}
