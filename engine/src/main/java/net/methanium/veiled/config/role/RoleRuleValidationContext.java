package net.methanium.veiled.config.role;

import net.methanium.veiled.game.content.role.roster.model.RosterConfiguration;

public record RoleRuleValidationContext(RosterConfiguration roster, int playerCount) {}
