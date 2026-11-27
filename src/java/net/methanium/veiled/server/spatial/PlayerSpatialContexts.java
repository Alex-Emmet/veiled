package net.methanium.veiled.server.spatial;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.spatial.*;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerSpatialContexts {
    private static final class Connection {
        long sequence, guidanceRevision;
        SpatialContextView view;
        GuidanceTarget target;
        boolean contextDirty;
        boolean guidanceDirty;
    }
    private final Map<ServerPlayer, Connection> connections = new IdentityHashMap<>();
    public SpatialContextUpdate current(ServerPlayer player) {
        var state = connections.get(player);
        return state == null ? new SpatialContextUpdate(0, Optional.empty())
            : new SpatialContextUpdate(state.sequence, Optional.ofNullable(state.view));
    }
    public SpatialContextUpdate attach(ServerPlayer player, SpatialContextView view) {
        var prepared = prepareAttachment(player, view);
        prepared.requireCurrent();
        prepared.install();
        return prepared.update();
    }
    public final class PreparedAttachment {
        private final ServerPlayer player;
        private final Connection before;
        private final Connection next;
        private final long sequence, guidanceRevision;
        private final GuidanceTarget target;
        private final SpatialContextView view;
        private final boolean contextDirty, guidanceDirty;

        private PreparedAttachment(ServerPlayer player, SpatialContextView proposed) {
            this.player = player;
            before = connections.get(player);
            sequence = before == null ? 0 : before.sequence;
            guidanceRevision = before == null ? 0 : before.guidanceRevision;
            target = before == null ? null : before.target;
            view = before == null ? null : before.view;
            contextDirty = before != null && before.contextDirty;
            guidanceDirty = before != null && before.guidanceDirty;
            next = new Connection();
            boolean changed = !Objects.equals(view, proposed);
            next.sequence = changed ? Math.incrementExact(sequence) : sequence;
            next.view = proposed;
            next.target = changed ? null : target;
            next.guidanceRevision = changed ? 0 : guidanceRevision;
            next.contextDirty = changed || contextDirty;
            next.guidanceDirty = !changed && guidanceDirty;
        }
        public SpatialContextUpdate update() {
            return new SpatialContextUpdate(next.sequence, Optional.ofNullable(next.view));
        }
        public void requireCurrent() {
            if (connections.get(player) != before || before != null && (before.sequence != sequence
                    || before.guidanceRevision != guidanceRevision || before.target != target || before.view != view
                    || before.contextDirty != contextDirty || before.guidanceDirty != guidanceDirty))
                throw new IllegalStateException("Spatial attachment changed during preparation");
        }
        public void install() { connections.put(player, next); }
    }
    public PreparedAttachment prepareAttachment(ServerPlayer player, SpatialContextView view) {
        return new PreparedAttachment(player, view);
    }
    public void clear(ServerPlayer player) {
        var state = connections.computeIfAbsent(player, ignored -> new Connection());
        updateContext(state, null);
    }
    private static void updateContext(Connection state, SpatialContextView view) {
        state.sequence = Math.incrementExact(state.sequence);
        state.view = view;
        state.target = null;
        state.guidanceRevision = 0;
        state.contextDirty = true;
        state.guidanceDirty = false;
    }
    public GuidanceTarget guidance(ServerPlayer player, String targetId, PositionTarget destination) {
        return guidance(player, targetId, destination, false, null);
    }

    public GuidanceTarget guidance(ServerPlayer player, String targetId, PositionTarget destination, boolean localOnly, UUID objectId) {
        var state = connections.get(player);
        if (state == null || state.view == null) throw new IllegalStateException("Guidance requires an active attachment");
        if (destination == null && state.target == null) return null;
        if (state.target != null && state.target.targetId().equals(targetId) && state.target.destination().equals(destination)
                && state.target.localOnly() == localOnly && Objects.equals(state.target.objectId(), objectId))
            return state.target;
        long revision = ++state.guidanceRevision;
        state.target = destination == null ? null : new GuidanceTarget(state.view.id(), targetId, revision, destination, localOnly, objectId);
        state.guidanceDirty = true;
        return state.target;
    }
    public void clearGuidance(ServerPlayer player, GuidanceTarget target) {
        var state = connections.get(player);
        if (target != null && state != null && state.target == target) guidance(player, target.targetId(), null);
    }

    public void publish(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Spatial publication requires server thread");
        for (var player : List.copyOf(connections.keySet())) {
            var state = connections.get(player);
            if (state == null || !owns(player, state)) continue;
            long sequence = state.sequence;
            try {
                if (state.contextDirty) {
                    ServerPlayNetworking.send(player, new SpatialContextPayload(current(player)));
                    if (!owns(player, state) || state.sequence != sequence) continue;
                    state.contextDirty = false;
                }
                if (state.guidanceDirty && !state.contextDirty) {
                    long revision = state.guidanceRevision;
                    var update = new GuidanceUpdate(state.view.id(), sequence, revision, Optional.ofNullable(state.target));
                    ServerPlayNetworking.send(player, new GuidancePayload(update));
                    if (owns(player, state) && state.sequence == sequence && state.guidanceRevision == revision)
                        state.guidanceDirty = false;
                }
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Spatial context or guidance delivery failed", failure);
            }
        }
    }
    public boolean canPublishDependents(ServerPlayer player, SpatialContextId id, long sequence) {
        var state = connections.get(player);
        return state != null && !state.contextDirty && state.sequence == sequence
            && state.view != null && state.view.id().equals(id) && owns(player, state);
    }
    private boolean owns(ServerPlayer player, Connection state) {
        return connections.get(player) == state && player.level().getServer().getPlayerList().getPlayer(player.getUUID()) == player;
    }
    public boolean hasConnection(ServerPlayer player) {
        return connections.containsKey(player);
    }
    public boolean hasAttachment(ServerPlayer player) {
        var state = connections.get(player);
        return state != null && state.view != null;
    }
    public void replacePlayer(ServerPlayer previous, ServerPlayer replacement) {
        var server = replacement.level().getServer();
        if (!server.isSameThread()) throw new IllegalStateException("Player replacement requires server thread");
        if (previous == replacement) return;
        if (previous.level().getServer() != server || !previous.getUUID().equals(replacement.getUUID())
                || previous.connection != replacement.connection) {
            throw new IllegalArgumentException("Different player connection");
        }
        if (hasConnection(replacement)) throw new IllegalStateException("Replacement was attached before transfer");
        var state = connections.remove(previous);
        if (state != null) connections.put(replacement, state);
        clear(replacement);
    }
    public boolean matches(ServerPlayer player, SpatialContextId id, long sequence) {
        var current = current(player);
        return current.contextSequence() == sequence && current.context().map(view -> view.id().equals(id)).orElse(false);
    }
    public void disconnect(ServerPlayer player) { connections.remove(player); }
}
