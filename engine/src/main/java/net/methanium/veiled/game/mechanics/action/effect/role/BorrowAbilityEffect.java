package net.methanium.veiled.game.mechanics.action.effect.role;

import java.util.UUID;

public record BorrowAbilityEffect(UUID owner, String copiedRoleId, String abilityId, int selectedRound) {}
