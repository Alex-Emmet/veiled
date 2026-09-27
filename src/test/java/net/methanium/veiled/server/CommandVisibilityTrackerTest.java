package net.methanium.veiled.server;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class CommandVisibilityTrackerTest {
    @Test
    void unchangedVisibilityRequiresNoRefresh() {
        var tracker = new CommandVisibilityTracker();
        var state = state(true, false);
        tracker.reset(state);

        assertEquals(CommandVisibilityTracker.RefreshScope.NONE, tracker.update(state));
    }

    @Test
    void adminOnlyChangeRefreshesAdministrators() {
        var tracker = new CommandVisibilityTracker();
        var before = new CommandVisibility(true, true, false, false, false, false,
            false, true, true, false);
        var after = new CommandVisibility(true, true, false, false, false, false,
            false, true, false, false);
        tracker.reset(before);

        assertEquals(CommandVisibilityTracker.RefreshScope.ADMINISTRATORS, tracker.update(after));
    }

    @Test
    void waitingChangeRefreshesAllPlayers() {
        var tracker = new CommandVisibilityTracker();
        tracker.reset(state(true, false));

        assertEquals(CommandVisibilityTracker.RefreshScope.ALL_PLAYERS, tracker.update(state(false, false)));
    }

    private static CommandVisibility state(boolean waiting, boolean canEnableRole) {
        return new CommandVisibility(waiting, false, false, false, false, false,
            false, canEnableRole, false, false);
    }
}
