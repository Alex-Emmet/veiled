package net.methanium.veiled.game.history.life;

import net.methanium.veiled.game.history.meeting.BallotRef;

public record ExecutionOrigin(int round, long tick, BallotRef ballot) {
    public ExecutionOrigin {
        if (round < 0 || tick < 0) throw new IllegalArgumentException("Invalid execution origin");
        if (ballot != null && ballot.round() > round) throw new IllegalArgumentException("Ballot follows execution origin");
    }
}
