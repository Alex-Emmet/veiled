package net.methanium.veiled.game.meeting;

import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.game.GameSession;

public record VoteResolutionContext(
    GameSession session,
    UUID nominee,
    Map<UUID, Boolean> baseVotes
) {
    public VoteResolutionContext(UUID nominee, Map<UUID, Boolean> baseVotes) {
        this(null, nominee, baseVotes);
    }
}
