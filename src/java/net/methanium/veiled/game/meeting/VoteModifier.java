package net.methanium.veiled.game.meeting;

@FunctionalInterface
public interface VoteModifier {
    VoteModifierSnapshot snapshot(VoteLockContext context);
}
