package net.methanium.veiled.client.navigation;

import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

record ClientNavigationObservation(ClientLevel level, long revision, NavigationSeedGeometry seed) {
    static final class Sampler {
        private ClientNavigationObservation current;
        private int tick;
        private BlockPos center;

        ClientNavigationObservation at(ClientLevel level, int nextTick, BlockPos nextCenter) {
            if (current != null && current.level() == level && tick == nextTick && center.equals(nextCenter)) return current;

            var seed = ClientNavigationObstacleTracker.seedGeometry(level, nextCenter);
            if (current == null) current = new ClientNavigationObservation(level, 0, seed);
            else if (current.level() != level || !current.seed().equals(seed))
                current = new ClientNavigationObservation(level, Math.incrementExact(current.revision()), seed);
            tick = nextTick;
            center = nextCenter.immutable();
            return current;
        }
    }
}
