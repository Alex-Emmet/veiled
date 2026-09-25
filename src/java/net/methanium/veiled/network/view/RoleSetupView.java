package net.methanium.veiled.network.view;

import java.util.List;

public record RoleSetupView(String presetId, List<RoleSetupEntryView> roles) {
    public RoleSetupView {
        roles = List.copyOf(roles);
    }
}
