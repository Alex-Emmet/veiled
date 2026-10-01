package net.methanium.veiled.network.view;

import java.util.List;

public record BookReferenceView(long revision, RosterConfigurationView baseRoster,
        List<String> availableRoleIds, List<String> guaranteedRoleIds, List<RolePublicView> roles) {
    public BookReferenceView {
        availableRoleIds = List.copyOf(availableRoleIds);
        guaranteedRoleIds = List.copyOf(guaranteedRoleIds);
        roles = List.copyOf(roles);
    }
}
