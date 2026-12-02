package net.methanium.veiled.client.navigation;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Set;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.minecraft.core.BlockPos;

final class ClientNavigationAccessParts {
    private final NavigationAccessPayload first;
    private final HashMap<Integer, Set<BlockPos>> parts = new HashMap<>();
    private NavigationAccessSnapshot snapshot;
    private boolean invalid;

    ClientNavigationAccessParts(NavigationAccessPayload first) { this.first = first; }
    long revision() { return first.revision(); }
    NavigationAccessSnapshot snapshot() { return snapshot; }

    boolean matches(NavigationManifestPayload manifest) {
        return manifest.paged() && manifest.matchId().equals(first.matchId())
            && manifest.contextSequence() == first.contextSequence() && manifest.hash().equals(first.graphHash());
    }

    void accept(NavigationAccessPayload part) {
        if (invalid) return;
        if (!first.graphHash().equals(part.graphHash()) || first.revision() != part.revision()
                || first.parts() != part.parts() || first.permitted() != part.permitted()) {
            invalid = true;
            snapshot = null;
            throw new IllegalArgumentException("Conflicting navigation access revision");
        }

        var before = parts.putIfAbsent(part.part(), part.blockedPositions());
        if (before != null && !before.equals(part.blockedPositions())) {
            invalid = true;
            snapshot = null;
            throw new IllegalArgumentException("Conflicting navigation access part");
        }

        if (snapshot == null && parts.size() == first.parts()) {
            var positions = new HashSet<BlockPos>();
            parts.values().forEach(positions::addAll);
            snapshot = new NavigationAccessSnapshot(first.revision(), first.permitted(), Set.of(), positions);
        }
    }
}
