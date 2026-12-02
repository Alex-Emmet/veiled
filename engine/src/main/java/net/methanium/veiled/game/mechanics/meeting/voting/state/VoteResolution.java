package net.methanium.veiled.game.mechanics.meeting.voting.state;

import java.util.Map;
import java.util.UUID;

public record VoteResolution(
    Map<UUID, Boolean> baseVotes,
    Map<UUID, Boolean> effectiveVotes,
    int yesCount,
    int requiredCount
) {}
