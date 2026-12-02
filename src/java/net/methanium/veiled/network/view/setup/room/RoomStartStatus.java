package net.methanium.veiled.network.view.setup.room;

import java.util.List;

public record RoomStartStatus(boolean ready, List<MatchSetupIssueView> issues, int unavailableRosterSize) {
    public RoomStartStatus {
        issues = List.copyOf(issues);
        if (unavailableRosterSize < 0 || ready && unavailableRosterSize != 0) {
            throw new IllegalArgumentException("Invalid room roster status");
        }
    }
    public RoomStartStatus(boolean ready, List<MatchSetupIssueView> issues) {
        this(ready, issues, 0);
    }
}
