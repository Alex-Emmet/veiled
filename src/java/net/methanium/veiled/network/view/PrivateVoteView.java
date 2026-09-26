package net.methanium.veiled.network.view;

public record PrivateVoteView(
    boolean yourTurn,
    long ticksRemaining
) {
    public static PrivateVoteView inactive() {
        return new PrivateVoteView(false, 0);
    }
}
