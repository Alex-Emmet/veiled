package net.methanium.veiled.server.spatial;

import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Objects;
import net.methanium.veiled.infrastructure.acoustic.geometry.PublishedRoomCollision;
import java.util.Set;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.spatial.BoundaryPayload;
import net.methanium.veiled.network.payload.spatial.BoundaryResyncPayload;
import net.methanium.veiled.position.PositionState;
import net.methanium.veiled.position.boundary.BoundaryCompiler;
import net.methanium.veiled.position.boundary.CompiledMovementPlan;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;

// Installs effective boundaries synchronously and coalesces only their revisioned publication.
public final class SpatialBoundaryService {
    private static final int RESYNC_INTERVAL_TICKS = 20;

    public record Projection(SpatialContextView context, ServerLevel level, PlayerMovementPlan plan,
            PublishedRoomCollision room) {
        public Projection(SpatialContextView context, ServerLevel level, PlayerMovementPlan plan) {
            this(context, level, plan, null);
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

    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final Projector projector;
    private final BoundaryCompiler compiler = new BoundaryCompiler();
    private final Map<ServerPlayer, Binding> bindings = new IdentityHashMap<>();
    private final Set<ServerPlayer> pending = java.util.Collections.newSetFromMap(new IdentityHashMap<>());
    private final Map<ServerPlayer, Integer> resyncAfter = new IdentityHashMap<>();
    private long planRevisions;

    public SpatialBoundaryService(MinecraftServer server, PlayerSpatialContexts contexts, Projector projector) {
        this.server = server;
        this.contexts = contexts;
        this.projector = projector;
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
        install(player, contexts.attach(player, projection.context()), projection);
    }

    // End-of-mutation diff pass for policy changes that do not pass through an assignment.
    public void refreshAll() {
        var governed = projector.governed();
        var current = java.util.Collections.newSetFromMap(new IdentityHashMap<ServerPlayer, Boolean>());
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
        var compiled = planChanged ? compiler.compile(plan.snapshot().volumes()) : previous.compiled();
        long planRevision = planChanged ? ++planRevisions : previous.planRevision();
        bindings.put(player, new Binding(player.connection, player.level(), update, plan, compiled, planRevision, projection.room()));
        if (changed) pending.add(player);
    }

    private void release(ServerPlayer player) {
        bindings.remove(player);
        pending.remove(player);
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
                ServerPlayNetworking.send(player, new BoundaryPayload(update));
                pending.remove(player);
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Boundary delivery failed and remains pending", failure);
            }
        }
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
        return projection == null ? Optional.empty() : Optional.of(compiler.compile(projection.plan().snapshot().volumes()));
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
        if (bindings.containsKey(player)) pending.add(player);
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
