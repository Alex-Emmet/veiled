package net.methanium.veiled.game.meeting;

import java.util.Map;
import java.util.UUID;

public record VoteResolution(
    Map<UUID, Boolean> baseVotes,
    Map<UUID, Boolean> effectiveVotes,
    int yesCount,
    int requiredCount
) {}
