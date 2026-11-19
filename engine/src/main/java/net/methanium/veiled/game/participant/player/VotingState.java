package net.methanium.veiled.game.participant.player;

public final class VotingState {
    private int deadYesVotesUsed;
    private final int deadYesVotesMaximum;

    public VotingState(
        int deadYesVotesMaximum
    ) {
        this.deadYesVotesMaximum =
            deadYesVotesMaximum;
    }

    public boolean hasDeadYesRemaining() {
        return deadYesVotesRemaining() > 0;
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
