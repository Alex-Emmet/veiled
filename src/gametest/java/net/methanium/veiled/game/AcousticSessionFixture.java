package net.methanium.veiled.game;

/** Package access to the existing test phase controls, without starting an unrelated role simulation. */
public final class AcousticSessionFixture {
    private AcousticSessionFixture() {}

    public static void phase(GameSession session, MatchPhase phase) {
        switch (phase) {
            case FREE_DAY -> session.beginFreeDayForTesting(0);
            case MEETING -> session.beginMeetingForTesting(0);
            default -> throw new IllegalArgumentException("Unsupported fixture phase " + phase);
        }
    }
}
