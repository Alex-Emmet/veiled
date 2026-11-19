package net.methanium.veiled.game.mechanics.meeting;

public final class EarlyEndThresholds {
    private EarlyEndThresholds() {}

    public static int requiredApprovals(int eligiblePlayers) {
        if (eligiblePlayers < 0) {
            throw new IllegalArgumentException("eligiblePlayers < 0");
        }

        return eligiblePlayers - eligiblePlayers / 3;
    }
}
