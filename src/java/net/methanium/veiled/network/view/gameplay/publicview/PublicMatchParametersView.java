package net.methanium.veiled.network.view.gameplay.publicview;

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

public record PublicMatchParametersView(List<PublicRoleRuleView> roleRules,
        List<String> publicHitmanTargetRoleIds) {
    public PublicMatchParametersView {
        roleRules = List.copyOf(roleRules);
        publicHitmanTargetRoleIds = List.copyOf(publicHitmanTargetRoleIds);
    }
    public PublicMatchParametersView() { this(List.of(), List.of()); }
}
