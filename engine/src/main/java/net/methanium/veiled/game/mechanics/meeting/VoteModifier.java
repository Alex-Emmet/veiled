package net.methanium.veiled.game.mechanics.meeting;

import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteLockContext;
import net.methanium.veiled.game.mechanics.meeting.voting.state.VoteModifierSnapshot;

@FunctionalInterface
public interface VoteModifier {
    VoteModifierSnapshot snapshot(VoteLockContext context);
}
