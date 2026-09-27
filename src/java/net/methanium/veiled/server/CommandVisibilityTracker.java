package net.methanium.veiled.server;

final class CommandVisibilityTracker {
    enum RefreshScope { NONE, ADMINISTRATORS, ALL_PLAYERS }

    private CommandVisibility previous;

    void reset(CommandVisibility current) {
        previous = current;
    }

    RefreshScope update(CommandVisibility current) {
        if (previous == null) {
            previous = current;
            return RefreshScope.NONE;
        }

        CommandVisibility old = previous;
        previous = current;
        if (old.equals(current)) return RefreshScope.NONE;
        if (old.waitingOperational() != current.waitingOperational()) {
            return RefreshScope.ALL_PLAYERS;
        }
        return RefreshScope.ADMINISTRATORS;
    }
}
