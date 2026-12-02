package net.methanium.veiled.infrastructure.navigation.search;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import net.minecraft.world.phys.Vec3;

/** Owner-thread recovery state. Failed/cancelled tasks never enter this cache. */
public final class NavigationSearchCache {
    private NavigationSearchKey unreachable;
    private NavigationSearchKey missingStart;
    private Vec3 missingPosition;
    public boolean unreachable() { return unreachable != null; }
    public boolean unavailable() { return unreachable != null || missingStart != null; }
    public boolean blocks(NavigationSearchKey key, Vec3 position) {
        return key.equals(unreachable) || key.equals(missingStart) && missingPosition.distanceToSqr(position) < .25;
    }
    public void remember(NavigationSearchKey key, Vec3 position, NavigationSearchResult result) {
        clear();
        if (result instanceof NavigationSearchResult.Unreachable) unreachable = key;
        else if (result instanceof NavigationSearchResult.NoStartingNode) { missingStart = key; missingPosition = position; }
    }
    public void clear() { unreachable = null; missingStart = null; missingPosition = null; }
}
