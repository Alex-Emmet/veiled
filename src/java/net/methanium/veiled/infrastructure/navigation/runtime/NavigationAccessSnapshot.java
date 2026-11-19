package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.Set;

/** Guidance overlay only. It cannot authorize interactions or movement on the server. */
public record NavigationAccessSnapshot(long revision, boolean permitted, Set<Integer> blockedPortals) {
    public NavigationAccessSnapshot { blockedPortals = Set.copyOf(blockedPortals); }
    public boolean allows(NavigationEdge edge) {
        return permitted && edge.portals().stream().noneMatch(blockedPortals::contains);
    }
}
