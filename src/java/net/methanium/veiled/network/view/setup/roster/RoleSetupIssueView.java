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

public record RoleSetupIssueView(RoleSetupIssueSeverity severity, String code, List<String> arguments,
        List<String> affectedPublicRoleIds) {
    public RoleSetupIssueView(RoleSetupIssueSeverity severity, String code, List<String> arguments) {
        this(severity, code, arguments, List.of());
    }
    public RoleSetupIssueView {
        arguments = List.copyOf(arguments);
        affectedPublicRoleIds = affectedPublicRoleIds.stream().distinct().sorted().toList();
    }
}
