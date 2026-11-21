package net.methanium.veiled.client.boundary;

import java.util.Optional;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.spatial.BoundaryResyncPayload;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.BoundaryCursor;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.methanium.veiled.spatial.SpatialContextCursor;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextView;

// Client-thread owner of the accepted boundary snapshot for the current spatial context.
public final class ClientBoundaryState {
    private static final long RESYNC_RETRY_MILLIS = 2_000;
    private static final int MAX_RESYNC_ATTEMPTS = 4;
    private static final BoundaryCompiler compiler = new BoundaryCompiler();
    private static final BoundaryCursor cursor = new BoundaryCursor();
    private static InstalledBoundary installed;
    private static long generation;
    private static BoundaryUpdate resyncFor;
    private static long resyncSentAt;
    private static int resyncAttempts;

    private ClientBoundaryState() {}

    public static void receive(SpatialContextCursor context, BoundaryUpdate next) {
        switch (cursor.classify(context, next)) {
            case STALE, DUPLICATE -> { }
            case CONFLICT -> {
                Veiled.LOGGER.error("Conflicting boundary revision {} in context {}", next.boundaryRevision(), next.contextId().value());
                requestResync(next);
            }
            case CHANGED -> {
                final CompiledMovementPlan plan;
                try {
                    plan = compiler.compile(next.snapshot().volumes());
                } catch (IllegalArgumentException rejected) {
                    // The last valid same-context state stays installed while the server resends.
                    Veiled.LOGGER.error("Rejected boundary revision {}", next.boundaryRevision(), rejected);
                    requestResync(next);
                    return;
                }
                cursor.commitAccepted(next);
                installed = new InstalledBoundary(next, plan);
                generation++;
                resyncFor = null;
            }
        }
    }

    // Absent until the server supplies a state for the current context.
    public static Optional<InstalledBoundary> installed() { return Optional.ofNullable(installed); }

    // Increments on every accepted install and every clear, so caches can detect a stale route or mesh.
    public static long generation() { return generation; }

    // A snapshot decoded before the new dimension loads must not constrain the previous one.
    public static CompiledMovementPlan collisionPlan(SpatialContextView context, String liveDimension) {
        return installed != null && context != null && context.id().equals(installed.update().contextId())
            && context.dimension().equals(liveDimension) ? installed.plan() : null;
    }

    public static boolean readyFor(SpatialContextId id, long sequence, long revision) {
        return cursor.readyFor(id, sequence, revision);
    }

    public static void clear() {
        cursor.clearForContextChange();
        installed = null;
        resyncFor = null;
        generation++;
    }

    // At most one request per context in flight, retried within a bounded budget; never falls back to empty.
    private static void requestResync(BoundaryUpdate rejected) {
        long now = System.currentTimeMillis();
        boolean sameContext = resyncFor != null && resyncFor.contextId().equals(rejected.contextId())
            && resyncFor.contextSequence() == rejected.contextSequence();
        if (sameContext && now - resyncSentAt < RESYNC_RETRY_MILLIS) return;
        if (!sameContext) resyncAttempts = 0;
        resyncFor = rejected;
        if (resyncAttempts >= MAX_RESYNC_ATTEMPTS) {
            if (resyncAttempts++ == MAX_RESYNC_ATTEMPTS) Veiled.LOGGER.error("Boundary synchronization keeps failing in context {}",
                rejected.contextId().value());
            return;
        }
        resyncAttempts++;
        resyncSentAt = now;
        if (ClientPlayNetworking.canSend(BoundaryResyncPayload.TYPE))
            ClientPlayNetworking.send(new BoundaryResyncPayload(rejected.contextId().value(), rejected.contextSequence()));
    }
}
