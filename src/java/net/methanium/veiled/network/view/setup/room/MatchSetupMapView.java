package net.methanium.veiled.network.view.setup.room;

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

public record MatchSetupMapView(String id, String displayName, int playerSlots,
        int executionPositions, boolean compatible, List<MatchSetupIssueView> issues) {
    public MatchSetupMapView { issues = List.copyOf(issues); }

    public java.util.Optional<MatchSetupIssueView> publicationIssue() {
        return issues.stream().filter(issue -> issue.code().startsWith("map.publication.")).findFirst();
    }
}
