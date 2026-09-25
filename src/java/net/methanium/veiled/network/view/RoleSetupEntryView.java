package net.methanium.veiled.network.view;

public record RoleSetupEntryView(RolePublicView role, boolean selected, RoleSetupAvailability availability) {
    public boolean selectable() {
        return availability == RoleSetupAvailability.AVAILABLE;
    }
}
