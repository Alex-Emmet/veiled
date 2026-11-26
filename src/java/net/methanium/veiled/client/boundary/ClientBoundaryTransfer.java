package net.methanium.veiled.client.boundary;

import java.util.Arrays;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.network.ClientPayloadDispatch;
import net.methanium.veiled.client.session.ClientRoomSession;
import net.methanium.veiled.client.session.ClientSpatialState;
import net.methanium.veiled.network.boundary.BoundaryGeometryTransfer;
import net.methanium.veiled.network.payload.spatial.BoundaryManifestPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPagePayload;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.minecraft.client.Minecraft;

final class ClientBoundaryTransfer {
    private static final long RETRY_NANOS = TimeUnit.SECONDS.toNanos(2);
    private static final ThreadPoolExecutor WORKER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), Thread.ofVirtual().name("veiled-boundary-geometry-", 0).factory());

    private static BoundaryManifestPayload manifest;
    private static byte[][] pages;
    private static int received;
    private static long progress;
    private static Future<?> compilation;
    private static long compileAttempt;
    private static BoundaryManifestPayload accepted;
    private static CompiledMovementPlan renderPlan;
    private static BoundaryRenderIndex renderIndex;

    private ClientBoundaryTransfer() {}

    static void receive(BoundaryManifestPayload next) {
        if (!ClientSpatialState.matches(next.contextId(), next.contextSequence())) return;

        if (accepted != null && accepted.boundaryRevision() == next.boundaryRevision()) {
            if (!accepted.equals(next)) ClientBoundaryState.requestResync(next.contextId(), next.contextSequence());
            return;
        }
        if (ClientBoundaryState.readyFor(next.contextId(), next.contextSequence(), next.boundaryRevision())) return;
        if (manifest != null && next.boundaryRevision() < manifest.boundaryRevision()) return;
        if (manifest != null && next.boundaryRevision() == manifest.boundaryRevision()
                && (pages != null || compilation != null)) {
            if (!manifest.equals(next)) retry();
            return;
        }

        cancelCompilation();
        manifest = next;
        pages = new byte[next.pageCount()][];
        received = 0;
        progress = System.nanoTime();
    }

    static void receive(BoundaryPagePayload page) {
        if (pages == null || !manifest.equals(page.manifest())) return;

        byte[] bytes = page.bytes();
        byte[] previous = pages[page.index()];
        if (previous != null) {
            if (!Arrays.equals(previous, bytes)) retry();
            return;
        }

        pages[page.index()] = bytes;
        progress = System.nanoTime();
        if (++received != pages.length) return;

        var completed = manifest;
        var geometry = pages;
        pages = null;
        var client = Minecraft.getInstance();
        var listener = client.getConnection();
        if (listener == null) return;
        var connection = listener.getConnection();
        var owner = ClientRoomSession.token(connection);
        long attempt = ++compileAttempt;
        compilation = WORKER.submit(() -> {
            try {
                var update = BoundaryGeometryTransfer.decode(completed, geometry);
                var plan = BoundaryCompiler.compileSnapshot(update.snapshot());
                client.execute(() -> ClientPayloadDispatch.applyOwned(owner, connection, () -> {
                    if (manifest != completed || compileAttempt != attempt) return;
                    accepted = completed;
                    manifest = null;
                    renderPlan = null;
                    renderIndex = null;
                    ClientSpatialState.receive(update, plan);
                }));
                var index = BoundaryRenderIndex.build(plan);
                client.execute(() -> ClientPayloadDispatch.applyOwned(owner, connection, () -> {
                    if (accepted != completed || compileAttempt != attempt) return;
                    compilation = null;
                    renderPlan = plan;
                    renderIndex = index;
                }));
            } catch (RuntimeException failure) {
                client.execute(() -> ClientPayloadDispatch.applyOwned(owner, connection, () -> {
                    if (compileAttempt != attempt) return;
                    compilation = null;
                    if (manifest == completed) {
                        Veiled.LOGGER.error("Rejected boundary geometry revision {}", completed.boundaryRevision(), failure);
                        retry();
                    } else if (accepted == completed) {
                        Veiled.LOGGER.error("Could not index boundary geometry revision {}", completed.boundaryRevision(), failure);
                    }
                }));
            }
        });
    }

    static BoundaryRenderIndex renderIndex(CompiledMovementPlan plan) { return plan == renderPlan ? renderIndex : null; }

    static boolean pending() { return manifest != null; }

    static void legacyAccepted(long revision) {
        if (manifest == null || manifest.boundaryRevision() <= revision) clear();
    }

    static void tick() {
        if (manifest != null && compilation == null && System.nanoTime() - progress >= RETRY_NANOS) retry();
    }

    private static void retry() {
        cancelCompilation();
        pages = null;
        progress = System.nanoTime();
        ClientBoundaryState.requestResync(manifest.contextId(), manifest.contextSequence());
    }

    private static void cancelCompilation() {
        if (compilation == null) return;
        compileAttempt++;
        compilation.cancel(true);
        compilation = null;
        WORKER.purge();
    }

    static void clear() {
        cancelCompilation();
        manifest = null;
        accepted = null;
        renderPlan = null;
        renderIndex = null;
        pages = null;
    }
}
