package net.methanium.veiled.game.history.meeting;

public record BallotRef(int round, long nominationId) {
    public BallotRef {
        if (round < 0 || nominationId < 0) throw new IllegalArgumentException("Invalid ballot reference");
    }
}
