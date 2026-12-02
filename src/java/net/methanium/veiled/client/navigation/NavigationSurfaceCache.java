package net.methanium.veiled.client.navigation;

import java.util.concurrent.CompletionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.search.NavigationRoute;
import net.methanium.veiled.infrastructure.world.worker.VeiledWorkerScheduler;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class NavigationSurfaceCache implements AutoCloseable {
    record GeometryKey(long connection, long context, long acceptedRoute, long revision, double halfWidth) {
        boolean sameRoute(GeometryKey other) {
            return connection == other.connection && context == other.context
                && acceptedRoute == other.acceptedRoute && halfWidth == other.halfWidth;
        }
    }

    record Key(GeometryKey geometry, long resources) {}
    record Input(GeometryKey key, RouteSupportSnapshot support, long startSegment, double base) {
        NavigationRoute route() { return support.route(); }
    }
    record Ready(Input input, RouteSurface.Mesh mesh) {}
    record Selection(Key key, RouteSurface.Mesh mesh, int progressOffset, double coverageEnd) {}
    record Extension(int progressOffset, double coverageEnd) {}

    // One detached build and one completion, each bounded by the route and section limits.
    private final WorldIoExecutor worker = new WorldIoExecutor(
        VeiledWorkerScheduler.boundedPool(VeiledWorkerScheduler.WorkerDomain.GEOMETRY_COMPILATION, 1, 1));
    private volatile GeometryKey wanted;
    private WorldIoExecutor.Submission<Ready> active;
    private GeometryKey building;
    private Ready retained;
    private long retainedEpoch;
    private GeometryKey failed;
    private long builds;
    private long stale;

    Selection select(Key key, Input input) {
        var desired = key == null ? null : key.geometry;
        wanted = desired;
        if (failed != null && !failed.equals(desired)) failed = null;
        receive(input, key);
        if (desired == null) {
            retained = null;
            return null;
        }
        if (retained != null && retained.input.key.equals(desired)) {
            retainedEpoch = key.resources;
            return new Selection(key, retained.mesh, 0, Double.POSITIVE_INFINITY);
        }

        var extension = retained == null ? null : extension(retained, input);
        if (extension == null) retained = null;
        if (active == null && failed == null) {
            var preceding = extension == null ? null : retained.mesh.before(extension.progressOffset);
            submit(input, preceding);
        }
        if (extension == null || retainedEpoch != key.resources) return null;
        return new Selection(new Key(retained.input.key, retainedEpoch), retained.mesh, extension.progressOffset, extension.coverageEnd);
    }

    static Extension extension(Ready previous, Input next) {
        var old = previous.input;
        if (!old.key.sameRoute(next.key) || next.startSegment < old.startSegment) return null;
        long shift = next.startSegment - old.startSegment;
        int oldSegments = old.route().segments().size();
        if (shift >= oldSegments - 1L) return null;
        int offset = (int) shift;
        int overlap = oldSegments - offset;
        if (next.route().segments().size() <= overlap || next.base != previous.mesh.distance(offset, 0)
                || !old.route().waypoints().subList(offset, oldSegments + 1).equals(next.route().waypoints().subList(0, overlap + 1))
                || !old.route().segments().subList(offset, oldSegments).equals(next.route().segments().subList(0, overlap))
                || !old.support.support().subList(offset, oldSegments).equals(next.support.support().subList(0, overlap))) return null;

        // The previous terminal cross-section can change when it acquires an outgoing join.
        return new Extension(offset, previous.mesh.distance(oldSegments - 1, 0));
    }

    private void submit(Input input, RouteSurface.Continuation preceding) {
        var submitted = worker.submit(() -> {
            var before = wanted;
            if (before == null || !input.key.sameRoute(before)) return null;
            var mesh = RouteSurface.build(input.support, input.base, input.key.halfWidth, preceding);
            var after = wanted;
            return after != null && input.key.sameRoute(after) ? new Ready(input, mesh) : null;
        });
        if (submitted.admitted()) {
            active = submitted;
            building = input.key;
            builds++;
        }
    }

    private void receive(Input input, Key key) {
        if (active == null || !active.workerFinished().isDone()) return;
        var desired = input == null ? null : input.key;
        try {
            var ready = active.completion().join();
            if (ready != null && ready.input.key.equals(desired)) {
                retained = ready;
                retainedEpoch = key.resources;
                Veiled.LOGGER.debug("Navigation surface built key={} builds={} joins={}",
                    ready.input.key, builds, ready.mesh.diagnostics());
            } else {
                stale++;
                if (retained == null && ready != null && input != null && extension(ready, input) != null) {
                    retained = ready;
                    retainedEpoch = -1;
                }
            }
        } catch (CompletionException failure) {
            if (building.equals(desired)) failed = building;
            Veiled.LOGGER.warn("Navigation surface build failed key={}", building, failure.getCause());
        } finally {
            active = null;
            building = null;
        }
    }

    void invalidate() { wanted = null; }

    boolean isCurrent(Key key) { return key.geometry.equals(wanted); }

    long builds() { return builds; }
    long stale() { return stale; }
    int completed() { return active != null && active.workerFinished().isDone() ? 1 : 0; }

    java.util.concurrent.CompletableFuture<Void> retire() {
        invalidate();
        active = null;
        retained = null;
        return worker.drain();
    }

    @Override public void close() { retire(); }
}
