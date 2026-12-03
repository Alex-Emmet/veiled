package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.session.lifecycle.*;

/** Package access to the existing test phase controls, without starting an unrelated role simulation. */
public final class AcousticSessionFixture {
    private AcousticSessionFixture() {}

    public static void beginPresentation(GameSession session) {
        try {
            var field = GameSession.class.getDeclaredField("shutdown");
            field.setAccessible(true);
            var shutdown = (SessionShutdown) field.get(session);
            shutdown.presentationStarted = true;
            session.presentation().beginMatch();
        } catch (ReflectiveOperationException failure) {
            throw new AssertionError("Could not start fixture presentation", failure);
        }
    }

    public static void phase(GameSession session, MatchPhase phase) {
        switch (phase) {
            case FREE_DAY -> session.beginFreeDayForTesting(0);
            case MEETING -> session.beginMeetingForTesting(0);
            case NIGHT_SELECTION -> session.beginLaterNightForTesting(session.currentTick());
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
    public static net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology emptyTopology() {
        var grid = new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticGrid(0, 0, 0, 0, 0, 0);
        var rooms = new net.methanium.veiled.infrastructure.acoustic.geometry.NightRoomIndexBuilder(grid);
        rooms.step(1);
        return new net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology(
            grid, rooms.finish(), java.util.List.of(), java.util.List.of());
    }

}
