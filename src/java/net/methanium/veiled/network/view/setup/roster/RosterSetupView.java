package net.methanium.veiled.network.view.setup.roster;

import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;


import java.util.List;

public record RosterSetupView(long revision, String sourcePresetId, int playerCount,
        List<RosterPresetOptionView> presets, List<RoleSetupArchetypeView> archetypes,
        List<RoleSetupEntryView> roles, List<RoleSetupIssueView> issues) {
    public RosterSetupView {
        presets = List.copyOf(presets);
        archetypes = List.copyOf(archetypes);
        roles = List.copyOf(roles);
        issues = List.copyOf(issues);
    }
    public boolean valid() {
        return issues.stream().noneMatch(issue -> issue.severity() == RoleSetupIssueSeverity.ERROR);
    }
}
