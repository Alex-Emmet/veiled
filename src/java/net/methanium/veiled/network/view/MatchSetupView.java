package net.methanium.veiled.network.view;

import java.util.List;
import net.methanium.veiled.map.validation.IssueSeverity;

public record MatchSetupView(long revision, MatchSetupRosterView roster, String selectedMapId,
        int overrideCount, int timingOverrideCount, int ruleOverrideCount, int advancedOverrideCount,
        int roleOverrideCount, List<LobbyParticipantView> participants,
        List<MatchSetupMapView> maps, List<MatchSetupIssueView> issues,
        net.methanium.veiled.config.LocatorBarMode locatorBarMode,
        net.methanium.veiled.config.LocatorBarMode defaultLocatorBarMode, boolean locatorBarOverridden) {
    public MatchSetupView {
        participants = List.copyOf(participants); maps = List.copyOf(maps); issues = List.copyOf(issues);
    }
    public MatchSetupView withRevision(long value) {
        return new MatchSetupView(value, roster, selectedMapId, overrideCount, timingOverrideCount,
            ruleOverrideCount, advancedOverrideCount, roleOverrideCount, participants, maps, issues,
            locatorBarMode, defaultLocatorBarMode, locatorBarOverridden);
    }
    public boolean ready() { return issues.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR); }
    public MatchSetupMapView selectedMap() {
        return maps.stream().filter(map -> map.id().equals(selectedMapId)).findFirst().orElse(null);
    }
}
