package net.methanium.veiled.network.view.reference;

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

public record BookReferenceView(long revision, RosterConfigurationView baseRoster,
        List<String> availableRoleIds, List<String> guaranteedRoleIds,
        List<PublicRoleRuleView> publicRoleRules, List<RolePublicView> roles) {
    public BookReferenceView {
        availableRoleIds = List.copyOf(availableRoleIds);
        guaranteedRoleIds = List.copyOf(guaranteedRoleIds);
        publicRoleRules = List.copyOf(publicRoleRules);
        roles = List.copyOf(roles);
    }
}
