package net.methanium.veiled.client.navigation;

import java.util.WeakHashMap;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientChunkEvents;
import net.fabricmc.fabric.api.event.lifecycle.v1.CommonLifecycleEvents;
import net.minecraft.world.level.ChunkPos;
import net.methanium.veiled.debug.performance.PerformanceCounter;
import net.methanium.veiled.debug.performance.PerformanceRegistry;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationSeedGeometry;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.core.BlockPos;

record ClientNavigationObservation(ClientLevel level, long revision, NavigationSeedGeometry seed) {
    static final class Sampler {
        private final Region region = new Region(ClientNavigationObstacleTracker.SEED_RADIUS);
        private final ClientNavigationObstacleTracker.CollisionSample sampler = new ClientNavigationObstacleTracker.CollisionSample(ClientNavigationObstacleTracker.SEED_RADIUS);
        private ClientNavigationObservation current;
        private Region.Key key;
        private ClientNavigationObstacleTracker.CollisionSample.Snapshot latest;
        private int tick;

        ClientNavigationObservation at(ClientLevel level, int nextTick, BlockPos nextCenter) {
            var nextKey = region.key(level, nextCenter);
            boolean sameRegionRevision = nextKey.equals(key);
            if (sameRegionRevision && (latest.cacheable() || tick == nextTick)) {
                PerformanceRegistry.shared.add(PerformanceCounter.NAVIGATION_OBSTACLE_CACHE_HITS, 1);
                return current;
            }

            long started = ClientDiagnostics.start();
            ClientNavigationObstacleTracker.CollisionSample.Snapshot capture;
            try (var ignored = PerformanceTimer.start(PerformanceStage.NAVIGATION_OBSTACLE_CAPTURE)) {
                capture = sampler.at(nextKey, key);
                if (capture != latest) {
                    var seed = ClientNavigationObstacleTracker.seedGeometry(capture);
                    if (current == null) current = new ClientNavigationObservation(level, 0, seed);
                    else if (current.level() != level || !current.seed().equals(seed))
                        current = new ClientNavigationObservation(level, Math.incrementExact(current.revision()), seed);
                }
            }
            ClientDiagnostics.finish(DiagnosticStage.NAVIGATION_OBSTACLES, started, capture.states().size());
            region.unknownDependencies(!capture.cacheable());
            key = nextKey;
            tick = nextTick;
            latest = capture;
            return current;
        }
    }

    static final class Region {
        static final int BELOW = 2, ABOVE = 4;
        private static final WeakHashMap<Region, Boolean> active = new WeakHashMap<>();
        private static long tagRevision;

        record Key(ClientLevel level, BlockPos center, long revision, long tags) {}

        private final int radius;
        private ClientLevel level;
        private BlockPos center;
        private long revision;
        private boolean unknownDependencies;

        Region(int radius) {
            this.radius = radius;
            synchronized (active) { active.put(this, true); }
        }

        Key key(ClientLevel level, BlockPos center) {
            synchronized (active) {
                this.level = level;
                this.center = center.immutable();
                return new Key(level, this.center, revision, tagRevision);
            }
        }

        void unknownDependencies(boolean value) {
            synchronized (active) { unknownDependencies = value; }
        }

        static void register() {
            ClientChunkEvents.CHUNK_LOAD.register((level, chunk) -> chunkChanged(level, chunk.getPos()));
            ClientChunkEvents.CHUNK_UNLOAD.register((level, chunk) -> chunkChanged(level, chunk.getPos()));
            CommonLifecycleEvents.TAGS_LOADED.register((registries, client) -> {
                synchronized (active) { tagRevision++; }
            });
        }

        static void blockChanged(ClientLevel level, BlockPos pos) {
            changed(level, pos.getX(), pos.getY(), pos.getZ(), pos.getX(), pos.getY(), pos.getZ());
        }

        private static void chunkChanged(ClientLevel level, ChunkPos pos) {
            int x = pos.x() << 4, z = pos.z() << 4;
            changed(level, x, Integer.MIN_VALUE, z, x + 15, Integer.MAX_VALUE, z + 15);
            ClientNavigationService.chunkGeometryChanged(level, pos);
        }

        private static void changed(ClientLevel level, int minX, int minY, int minZ, int maxX, int maxY, int maxZ) {
            synchronized (active) {
                for (var region : active.keySet()) {
                    if (region.level != level) continue;
                    var center = region.center;
                    int radius = region.radius;
                    if (region.unknownDependencies || maxX >= center.getX() - radius && minX <= center.getX() + radius
                            && maxY >= center.getY() - BELOW && minY <= center.getY() + ABOVE
                            && maxZ >= center.getZ() - radius && minZ <= center.getZ() + radius) region.revision++;
                }
            }
        }
    }
}
