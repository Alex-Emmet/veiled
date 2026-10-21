package net.methanium.veiled.navigation;

import java.util.Set;

/** Guidance overlay only. It cannot authorize interactions or movement on the server. */
public record NavigationAccessSnapshot(long revision, boolean permitted, Set<Integer> blockedPortals) {
    public NavigationAccessSnapshot { blockedPortals = Set.copyOf(blockedPortals); }
    public boolean allows(NavigationEdge edge) {
        return permitted && edge.portals().stream().noneMatch(blockedPortals::contains);
    }
}
