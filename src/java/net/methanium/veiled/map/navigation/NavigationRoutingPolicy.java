package net.methanium.veiled.map.navigation;

public enum NavigationRoutingPolicy {
    AUTHORED_REQUIRED,
    LEGACY_PREFERRED;

    public boolean permitsPhysicalFallback() {
        return this == LEGACY_PREFERRED;
    }
}
