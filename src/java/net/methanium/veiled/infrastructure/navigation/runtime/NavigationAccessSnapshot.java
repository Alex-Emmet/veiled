package net.methanium.veiled.infrastructure.navigation.runtime;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;


import java.util.Set;
import net.minecraft.core.BlockPos;

/** Guidance overlay only. It cannot authorize interactions or movement on the server. */
public record NavigationAccessSnapshot(long revision, boolean permitted, Set<Integer> blockedPortals, Set<BlockPos> blockedPositions) {
    public NavigationAccessSnapshot(long revision, boolean permitted, Set<Integer> blockedPortals) {
        this(revision, permitted, blockedPortals, Set.of());
    }

    public NavigationAccessSnapshot {
        blockedPortals = Set.copyOf(blockedPortals);
        blockedPositions = blockedPositions.stream().map(BlockPos::immutable).collect(java.util.stream.Collectors.toUnmodifiableSet());
    }
    public boolean allows(NavigationEdge edge) {
        return permitted && edge.portals().stream().noneMatch(blockedPortals::contains);
    }
}
