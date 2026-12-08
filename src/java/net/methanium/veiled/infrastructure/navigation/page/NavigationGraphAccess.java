package net.methanium.veiled.infrastructure.navigation.page;

import java.io.IOException;
import java.util.function.ToDoubleFunction;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.page.NavigationNodeRef;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.world.phys.Vec3;

public interface NavigationGraphAccess {
    interface Sharded extends NavigationGraphAccess {
        @Override default NavigationPageLookup acquire(NavigationPageId page) {
            return acquire(ShardedNavigationPage.Key.nodes(page, 0));
        }

        @Override NavigationPageLookup acquire(ShardedNavigationPage.Key key);
    }

    NavigationArtifactIdentity identity();
    NavigationPageLookup acquire(NavigationPageId page);
    default NavigationPageLookup acquire(ShardedNavigationPage.Key key) { return acquire(key.coordinate()); }
    default NavigationPageLookup acquire(ShardedNavigationPage.Key key, Runnable checkpoint) {
        checkpoint.run();
        return acquire(key);
    }

    default NavigationPageLease require(ShardedNavigationPage.Key key) throws IOException {
        return require(key, () -> {});
    }

    default NavigationPageLease require(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        return switch (acquire(key, checkpoint)) {
            case NavigationPageLookup.Missing ignored -> throw new NavigationPagePending(key);
            case NavigationPageLookup.Absent ignored -> throw new IOException("Route references an absent navigation page " + key);
            case NavigationPageLookup.Failed(var page, var failure) -> throw new IOException("Navigation page " + page.value() + " failed", failure);
            case NavigationPageLookup.Available(var lease) -> lease;
        };
    }

    default ShardedNavigationPage.Node requireNode(NavigationNodeRef ref) throws IOException {
        return requireNode(ref, () -> {});
    }

    default ShardedNavigationPage.Node requireNode(NavigationNodeRef ref, Runnable checkpoint) throws IOException {
        try (var lease = require(ShardedNavigationPage.Key.nodes(ref.page(), ref.shard()), checkpoint)) {
            if (ref.localId() >= lease.nodeCount()) throw new IOException("Route references an absent navigation node " + ref);
            return lease.node(ref.localId());
        }
    }

    default NavigationGoalCursor goalsIn(PositionRegion target) { return new NavigationGoalCursor(target); }

    default ToDoubleFunction<Vec3> remainingCost(PositionTarget target) { return ignored -> 0; }
}
