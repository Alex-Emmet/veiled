package net.methanium.veiled.network.view;

import java.util.List;

public record BookReferenceView(long revision, RosterConfigurationView baseRoster,
        List<String> availableRoleIds, List<RolePublicView> roles) {
    public BookReferenceView {
        availableRoleIds = List.copyOf(availableRoleIds);
        roles = List.copyOf(roles);
    }
}
