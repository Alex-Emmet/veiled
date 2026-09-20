package net.methanium.veiled.game.meeting;

import java.util.UUID;

@FunctionalInterface
public interface VoteModifier {
    boolean modify(
        UUID voter,
        boolean baseVote,
        VoteResolutionContext context
    );
}