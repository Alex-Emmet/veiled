package net.methanium.veiled.server.spatial;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.spatial.*;
import net.methanium.veiled.spatial.*;
import net.methanium.veiled.map.model.position.PositionTarget;
import net.minecraft.server.level.ServerPlayer;

public final class PlayerSpatialContexts {
    private static final class Connection {
        long sequence, guidanceRevision;
        SpatialContextView view;
        GuidanceTarget target;
    }
    private final Map<ServerPlayer, Connection> connections = new IdentityHashMap<>();
    public SpatialContextUpdate current(ServerPlayer player) {
        var state = connections.get(player);
        return state == null ? new SpatialContextUpdate(0, Optional.empty())
            : new SpatialContextUpdate(state.sequence, Optional.ofNullable(state.view));
    }
    public SpatialContextUpdate attach(ServerPlayer player, SpatialContextView view) {
        var state = connections.computeIfAbsent(player, ignored -> new Connection());
        if (!Objects.equals(state.view, view)) {
            state.sequence++; state.view = view; state.target = null; state.guidanceRevision = 0;
            ServerPlayNetworking.send(player, new SpatialContextPayload(current(player)));
        }
        return current(player);
    }
    public void clear(ServerPlayer player) {
        var state = connections.computeIfAbsent(player, ignored -> new Connection());
        state.sequence++; state.view = null; state.target = null; state.guidanceRevision = 0;
        ServerPlayNetworking.send(player, new SpatialContextPayload(current(player)));
    }
    public void guidance(ServerPlayer player, String targetId, PositionTarget destination) {
        var state = connections.get(player);
        if (state == null || state.view == null) throw new IllegalStateException("Guidance requires an active attachment");
        if (destination == null && state.target == null) return;
        if (state.target != null && state.target.targetId().equals(targetId) && state.target.destination().equals(destination)) return;
        long revision = ++state.guidanceRevision;
        state.target = destination == null ? null : new GuidanceTarget(state.view.id(), targetId, revision, destination);
        ServerPlayNetworking.send(player, new GuidancePayload(new GuidanceUpdate(state.view.id(), state.sequence, revision, Optional.ofNullable(state.target))));
    }
    public boolean matches(ServerPlayer player, SpatialContextId id, long sequence) {
        var current = current(player);
        return current.contextSequence() == sequence && current.context().map(view -> view.id().equals(id)).orElse(false);
    }
    public void disconnect(ServerPlayer player) { connections.remove(player); }
}
