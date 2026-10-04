package net.methanium.veiled.network.view;

import java.util.List;

public record MatchSetupMapView(String id, String displayName, int playerSlots,
        int executionPositions, boolean compatible, List<MatchSetupIssueView> issues) {
    public MatchSetupMapView { issues = List.copyOf(issues); }
}
