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
        var before = new CommandVisibility(java.util.Set.of(
            net.methanium.veiled.command.CommandCapability.CONFIGURE_WAITING,
            net.methanium.veiled.command.CommandCapability.DISABLE_ROLE));
        var after = state(true, false);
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
        var capabilities = java.util.EnumSet.noneOf(net.methanium.veiled.command.CommandCapability.class);
        if (waiting) capabilities.add(net.methanium.veiled.command.CommandCapability.CONFIGURE_WAITING);
        if (canEnableRole) capabilities.add(net.methanium.veiled.command.CommandCapability.ENABLE_ROLE);
        return new CommandVisibility(capabilities);
    }
}
