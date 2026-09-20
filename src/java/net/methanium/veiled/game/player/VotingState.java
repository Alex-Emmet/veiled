package net.methanium.veiled.game.player;

import net.methanium.veiled.game.meeting.HandState;

public final class VotingState {
    private HandState handState =
        HandState.DOWN;

    private int deadYesVotesUsed;
    private final int deadYesVotesMaximum;

    public VotingState(
        int deadYesVotesMaximum
    ) {
        this.deadYesVotesMaximum =
            deadYesVotesMaximum;
    }

    public HandState handState() {
        return handState;
    }

    public void toggleHand() {
        handState =
            handState == HandState.UP
                ? HandState.DOWN
                : HandState.UP;
    }

    public int deadYesVotesRemaining() {
        return Math.max(
            0,
            deadYesVotesMaximum
                - deadYesVotesUsed
        );
    }

    public boolean consumeDeadYes() {
        if (deadYesVotesRemaining()
                <= 0) {
            return false;
        }

        deadYesVotesUsed++;
        return true;
    }
}