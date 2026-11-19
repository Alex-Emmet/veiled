package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.Set;

/** Mutable, planner-worker-confined overlay over immutable published edges. */
public final class NavigationEdgeCosts {
    private NavigationAccessSnapshot access;
    private final Set<NavigationEdge> obstructed = Collections.newSetFromMap(new IdentityHashMap<>());

    public NavigationEdgeCosts(NavigationAccessSnapshot access) { this.access = access; }
    public double cost(NavigationEdge edge) {
        return access.allows(edge) && !obstructed.contains(edge) ? edge.cost() : Double.POSITIVE_INFINITY;
    }
    public void access(NavigationAccessSnapshot next) { access = next; }
    public void obstruction(NavigationEdge edge, boolean blocked) {
        if (blocked) obstructed.add(edge); else obstructed.remove(edge);
    }
}
