package net.methanium.veiled.client.navigation;

import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

record ClientNavigationObservation(ClientLevel level, long revision, NavigationSeedGeometry seed) {
    private static final AtomicLong geometryRevision = new AtomicLong();

    record GeometryKey(ClientLevel level, BlockPos center, long revision) {
        GeometryKey(ClientLevel level, BlockPos center) {
            this(level, center.immutable(), geometryRevision.get());
        }
    }

    static void register() {
        ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> invalidateGeometry());
        ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> invalidateGeometry());
    }

    static void invalidateGeometry() { geometryRevision.incrementAndGet(); }

    static final class Sampler {
        private ClientNavigationObservation current;
        private GeometryKey key;
        private int tick;
        private boolean cacheable;

        ClientNavigationObservation at(ClientLevel level, int nextTick, BlockPos nextCenter) {
            var nextKey = new GeometryKey(level, nextCenter);
            if (nextKey.equals(key) && (cacheable || tick == nextTick)) {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS, 1);
                return current;
            }

            ClientNavigationObstacleTracker.SeedCapture capture;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_OBSTACLE_CAPTURE)) {
                capture = ClientNavigationObstacleTracker.seedGeometry(level, nextCenter);
            }
            var seed = capture.seed();
            if (current == null) current = new ClientNavigationObservation(level, 0, seed);
            else if (current.level() != level || !current.seed().equals(seed))
                current = new ClientNavigationObservation(level, Math.incrementExact(current.revision()), seed);
            key = nextKey;
            tick = nextTick;
            cacheable = capture.cacheable();
            return current;
        }
    }
}
