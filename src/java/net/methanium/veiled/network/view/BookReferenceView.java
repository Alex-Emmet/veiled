package net.methanium.veiled.network.view;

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
