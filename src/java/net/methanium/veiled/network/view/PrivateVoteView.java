package net.methanium.veiled.network.view;

public record PrivateVoteView(
    boolean yourTurn,
    long ticksRemaining,
    net.methanium.veiled.game.meeting.VoteIntent lockedIntent
) {
    public static PrivateVoteView inactive() {
        return new PrivateVoteView(false, 0, null);
    }
}
