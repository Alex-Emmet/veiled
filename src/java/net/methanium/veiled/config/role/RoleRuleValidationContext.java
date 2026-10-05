package net.methanium.veiled.config.role;

import net.methanium.veiled.game.role.RosterConfiguration;

public record RoleRuleValidationContext(RosterConfiguration roster, int playerCount) {}
