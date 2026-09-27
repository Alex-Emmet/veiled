package net.methanium.veiled.network.view;

import java.util.List;

public record RoleSetupView(long revision, String sourcePresetId, int playerCount,
        List<RosterPresetOptionView> presets, List<RoleSetupArchetypeView> archetypes,
        List<RoleSetupEntryView> roles, List<RoleSetupIssueView> issues) {
    public RoleSetupView {
        presets = List.copyOf(presets);
        archetypes = List.copyOf(archetypes);
        roles = List.copyOf(roles);
        issues = List.copyOf(issues);
    }
    public boolean valid() {
        return issues.stream().noneMatch(issue -> issue.severity() == RoleSetupIssueSeverity.ERROR);
    }
}
