package net.methanium.veiled.game;

/** Package access to the existing test phase controls, without starting an unrelated role simulation. */
public final class AcousticSessionFixture {
    private AcousticSessionFixture() {}

    public static void phase(GameSession session, MatchPhase phase) {
        switch (phase) {
            case FREE_DAY -> session.beginFreeDayForTesting(0);
            case MEETING -> session.beginMeetingForTesting(0);
            case RETURN_HOME -> {
                // Exercise the projection without launching an unrelated meeting/role resolution.
                try {
                    var lifecycleField = GameSession.class.getDeclaredField("lifecycle");
                    lifecycleField.setAccessible(true);
                    var lifecycle = lifecycleField.get(session);
                    var phasesField = lifecycle.getClass().getDeclaredField("phases");
                    phasesField.setAccessible(true);
                    ((PhaseController) phasesField.get(lifecycle)).begin(MatchPhase.RETURN_HOME, 0, 100);
                } catch (ReflectiveOperationException failure) { throw new IllegalStateException(failure); }
            }
            default -> throw new IllegalArgumentException("Unsupported fixture phase " + phase);
        }
    }
}
