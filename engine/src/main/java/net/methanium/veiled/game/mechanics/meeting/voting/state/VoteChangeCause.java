package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.UUID;

public record VoteChangeCause(String reasonId, UUID sourcePlayer, String sourceRoleId, String sourceAbilityId) {}
