package net.methanium.veiled.game.meeting;

import java.util.List;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.player.GamePlayer;

public record VoteResolutionInput(
    UUID nominee,
    List<GamePlayer> players,
    Map<UUID, VoteIntent> lockedIntents
) {}
