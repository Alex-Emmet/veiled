package net.methanium.veiled.network.view;

public record EarlyEndVoteView(boolean active, boolean canCall, long ticksRemaining) {
    public static EarlyEndVoteView inactive() {
        return new EarlyEndVoteView(false, false, 0);
    }
}
