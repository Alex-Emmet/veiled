package net.methanium.veiled.server.spatial;

import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.Future;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.geometry.PublishedRoomCollision;
import net.methanium.veiled.network.boundary.BoundaryGeometryTransfer;
import net.methanium.veiled.network.payload.spatial.BoundaryManifestPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPagePayload;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryResyncPayload;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.BoundaryGeometryContract;
import net.methanium.veiled.position.boundary.CompiledBoundaryVolume;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.network.chat.Component;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

// Installs effective boundaries synchronously and coalesces only their revisioned publication.
public final class SpatialBoundaryService {
    private static final int RESYNC_INTERVAL_TICKS = 20;
    private static final int ACTIVE_DELIVERIES = 8;
    private static final ThreadPoolExecutor ENCODER = new ThreadPoolExecutor(0, 1, 15, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(ACTIVE_DELIVERIES), Thread.ofVirtual().name("veiled-boundary-encode-", 0).factory());

    public record Projection(SpatialContextView context, ServerLevel level, PlayerMovementPlan plan,
            PublishedRoomCollision room, CompiledBoundaryVolume mapBoundary) {
        public Projection(SpatialContextView context, ServerLevel level, PlayerMovementPlan plan,
                PublishedRoomCollision room) {
            this(context, level, plan, room, null);
        }

        public Projection(SpatialContextView context, ServerLevel level, PlayerMovementPlan plan) {
            this(context, level, plan, null, null);
        }
    }

    public interface Projector {
        // Null when no boundary policy governs the player. A state override projects a prospective placement.
        Projection project(ServerPlayer player, Optional<PositionState> override);
        void acceptedMovement(ServerPlayer player);
        List<ServerPlayer> governed();
    }

    // Bound to the exact player object and connection, so a reconnect never inherits a delivery or checkpoint.
    private record Binding(Object connection, ServerLevel level, BoundaryUpdate update, PlayerMovementPlan plan,
            CompiledMovementPlan compiled, long planRevision,
            PublishedRoomCollision room) {}

    private static final class Delivery {
        final Future<BoundaryGeometryTransfer> encoding;
        int nextPage;
        boolean manifestSent;

        Delivery(BoundaryUpdate update) {
            encoding = ENCODER.submit(() -> BoundaryGeometryTransfer.encode(update));
        }
    }

    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final Projector projector;
    private final AssetSendScheduler assets;
    private final Map<ServerPlayer, Binding> bindings = new IdentityHashMap<>();
    private final Map<ServerPlayer, Delivery> deliveries = new IdentityHashMap<>();
    private final Set<ServerPlayer> pending = Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ServerPlayer, Integer> resyncAfter = new IdentityHashMap<>();
    private long planRevisions;

    public SpatialBoundaryService(MinecraftServer server, PlayerSpatialContexts contexts, Projector projector,
            AssetSendScheduler assets) {
        this.server = server;
        this.contexts = contexts;
        this.projector = projector;
        this.assets = assets;
    }

    public void refresh(ServerPlayer player) {
        requireServerThread();
        var projection = projector.project(player, Optional.empty());
        if (projection == null) {
            var context = contexts.current(player).context().orElse(null);
            if (context != null && context.dimension().equals(player.level().dimension().identifier().toString()))
                projection = new Projection(context, player.level(), PlayerMovementPlan.UNRESTRICTED);
        }
        if (projection == null || player.level() != projection.level()) {
            release(player);
            return;
        }
        if (BoundaryGeometryContract.V2.equals(projection.plan().snapshot().contract()) && !supportsV2(player)) {
            if (player.connection.isAcceptingMessages())
                player.connection.disconnect(Component.translatable("disconnect.veiled.boundary_protocol"));
            return;
        }
        install(player, contexts.attach(player, projection.context()), projection);
    }

    // End-of-mutation diff pass for policy changes that do not pass through an assignment.
    public void refreshAll() {
        var governed = projector.governed();
        var current = Collections.newSetFromMap(new IdentityHashMap<ServerPlayer, Boolean>());
        current.addAll(governed);
        for (var player : server.getPlayerList().getPlayers())
            if (contexts.hasAttachment(player)) current.add(player);
        current.forEach(this::refresh);
        for (var player : List.copyOf(bindings.keySet())) if (!current.contains(player)) release(player);
    }

    private void install(ServerPlayer player, SpatialContextUpdate attached, Projection projection) {
        var plan = projection.plan();
        var view = attached.context().orElseThrow();
        var previous = bindings.get(player);
        var old = previous == null ? null : previous.update();
        boolean sameAttachment = old != null && previous.connection() == player.connection
            && old.contextId().equals(view.id()) && old.contextSequence() == attached.contextSequence();
        boolean changed = !sameAttachment || !old.snapshot().equals(plan.snapshot());
        long revision = !sameAttachment ? 1 : changed ? Math.incrementExact(old.boundaryRevision()) : old.boundaryRevision();
        var update = changed ? new BoundaryUpdate(view.id(), attached.contextSequence(), revision, plan.snapshot()) : old;
        // Legacy guards and position revisions change the plan even when wire geometry is equal.
        boolean planChanged = !sameAttachment || previous.level() != player.level() || !previous.plan().equals(plan)
            || !Objects.equals(previous.room(), projection.room());
        if (!planChanged && !changed) return;
        var compiled = old != null && old.snapshot().equals(plan.snapshot())
            ? previous.compiled() : BoundaryCompiler.compileSnapshot(plan.snapshot(), projection.mapBoundary());
        long planRevision = planChanged ? ++planRevisions : previous.planRevision();
        bindings.put(player, new Binding(player.connection, player.level(), update, plan, compiled, planRevision, projection.room()));
        if (changed) {
            cancelDelivery(player);
            pending.add(player);
        }
    }

    private void release(ServerPlayer player) {
        bindings.remove(player);
        pending.remove(player);
        cancelDelivery(player);
    }

    private void cancelDelivery(ServerPlayer player) {
        var delivery = deliveries.remove(player);
        if (delivery == null) return;
        assets.cancel(delivery);
        if (delivery.encoding.cancel(true)) ENCODER.purge();
    }

    public void flush() {
        requireServerThread();
        for (var player : List.copyOf(pending)) {
            var binding = bindings.get(player);
            if (binding == null || !owns(player, binding)) {
                release(player);
                continue;
            }
            var update = binding.update();
            if (!contexts.canPublishDependents(player, update.contextId(), update.contextSequence())) continue;
            try {
                if (BoundaryGeometryContract.V1.equals(update.snapshot().contract())) {
                    ServerPlayNetworking.send(player, new BoundaryPayload(update));
                    pending.remove(player);
                } else {
                    sendPages(player, update);
                }
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Boundary delivery failed and remains pending", failure);
            }
        }
    }

    private void sendPages(ServerPlayer player, BoundaryUpdate update) {
        var delivery = deliveries.get(player);
        if (delivery == null) {
            if (deliveries.size() >= ACTIVE_DELIVERIES) return;
            deliveries.put(player, new Delivery(update));
            return;
        }
        if (!delivery.encoding.isDone()) return;

        final BoundaryGeometryTransfer transfer;
        try {
            transfer = delivery.encoding.get();
        } catch (ExecutionException failure) {
            cancelDelivery(player);
            pending.remove(player);
            Veiled.LOGGER.error("Could not encode boundary revision {}", update.boundaryRevision(), failure.getCause());
            player.connection.disconnect(Component.translatable("disconnect.veiled.boundary_protocol"));
            return;
        } catch (InterruptedException interrupted) {
            Thread.currentThread().interrupt();
            return;
        }

        assets.offer(delivery, player, () -> delivery.manifestSent
            ? transfer.manifest().pageLength(delivery.nextPage) + 256L
            : 256L, sender -> {
            var binding = bindings.get(player);
            if (deliveries.get(player) != delivery || binding == null || binding.update() != update
                    || !owns(player, binding)
                    || !contexts.canPublishDependents(player, update.contextId(), update.contextSequence())) return false;

            if (!delivery.manifestSent) {
                sender.send(transfer.manifest());
                delivery.manifestSent = true;
                return true;
            }

            sender.send(transfer.pages().get(delivery.nextPage));
            delivery.nextPage++;
            if (delivery.nextPage < transfer.pages().size()) return true;
            deliveries.remove(player);
            pending.remove(player);
            return false;
        });
    }

    public static boolean supportsV2(ServerPlayer player) {
        return ServerPlayNetworking.canSend(player, BoundaryManifestPayload.TYPE)
            && ServerPlayNetworking.canSend(player, BoundaryPagePayload.TYPE);
    }

    // The plan the movement adapter must enforce now, or null when nothing constrains this pose.
    public CompiledMovementPlan collisionPlan(ServerPlayer player) {
        var binding = bindings.get(player);
        if (binding == null || !owns(player, binding) || player.level() != binding.level()) return null;
        var update = binding.update();
        return contexts.matches(player, update.contextId(), update.contextSequence()) ? binding.compiled() : null;
    }

    public PublishedRoomCollision roomCollision(ServerPlayer player) {
        return collisionPlan(player) == null ? null : bindings.get(player).room();
    }

    public long planRevision(ServerPlayer player) {
        var binding = bindings.get(player);
        return binding == null ? 0 : binding.planRevision();
    }

    public Optional<BoundaryUpdate> installed(ServerPlayer player) {
        return Optional.ofNullable(bindings.get(player)).map(Binding::update);
    }

    // The prospective plan once the assignment is placed and activated, without installing it.
    public Optional<CompiledMovementPlan> prospective(ServerPlayer player, PositionState state) {
        var projection = projector.project(player, Optional.of(state));
        if (projection == null) return Optional.empty();

        var snapshot = projection.plan().snapshot();
        var previous = bindings.get(player);
        if (previous != null && previous.update().snapshot().equals(snapshot)) return Optional.of(previous.compiled());
        return Optional.of(BoundaryCompiler.compileSnapshot(snapshot, projection.mapBoundary()));
    }

    public void acceptedMovement(ServerPlayer player) {
        projector.acceptedMovement(player);
        if (bindings.containsKey(player)) refresh(player);
    }

    // Rate limited before projection; replies with the current snapshot without increasing its revision.
    public void requestResync(ServerPlayer player, BoundaryResyncPayload request) {
        requireServerThread();
        int tick = server.getTickCount();
        var binding = bindings.get(player);
        if (binding == null || !owns(player, binding) || tick < resyncAfter.getOrDefault(player, 0)) return;
        resyncAfter.put(player, tick + RESYNC_INTERVAL_TICKS);
        if (!contexts.matches(player, new SpatialContextId(request.contextId()), request.contextSequence())) return;
        var view = contexts.current(player).context().orElseThrow();
        if (!player.level().dimension().identifier().toString().equals(view.dimension())) return;
        refresh(player);
        if (bindings.containsKey(player)) {
            cancelDelivery(player);
            pending.add(player);
        }
    }

    public void disconnect(ServerPlayer player) {
        release(player);
        resyncAfter.remove(player);
    }

    private boolean owns(ServerPlayer player, Binding binding) {
        return binding.connection() == player.connection && server.getPlayerList().getPlayer(player.getUUID()) == player;
    }

    private void requireServerThread() {
        if (!server.isSameThread()) throw new IllegalStateException("Boundary installation requires the server thread");
    }

}
