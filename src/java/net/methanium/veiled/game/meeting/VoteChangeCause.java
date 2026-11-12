package net.methanium.veiled.game.meeting;

import java.util.UUID;

public record VoteChangeCause(String reasonId, UUID sourcePlayer, String sourceRoleId, String sourceAbilityId) {}
