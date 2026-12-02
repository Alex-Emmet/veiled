package net.methanium.veiled.server;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.audience.ObserverMode;
import net.minecraft.server.level.ServerPlayer;

import java.util.LinkedHashMap;

final class PrivateMatchObserverPlacement<C> {
    private enum State { PENDING, PRESENTING, ENTERED, DECLINED }
    private record Assignment<C>(C player, UUID match, State state, long due, int failures) {}
    interface Access<C> {
        java.util.List<C> connected();
        UUID id(C player);
        UUID eligible(C player);
        boolean blocked(UUID player);
        boolean observing(C player, UUID match);
        void enter(C player);
        void publish(C player);
    }
    private final Access<C> access;
    private final LinkedHashMap<UUID, Assignment<C>> assignments = new LinkedHashMap<>();

    PrivateMatchObserverPlacement(Access<C> access) { this.access = java.util.Objects.requireNonNull(access); }

    void connected(C player) {
        var match = access.eligible(player);
        if (match == null) return;
        var previous = assignments.get(access.id(player));
        if (previous != null && previous.player() == player && previous.match().equals(match)) return;
        assignments.put(access.id(player), new Assignment<>(player, match, State.PENDING, 0, 0));
    }

    void activated(UUID match) {
        for (var player : access.connected()) {
            if (match.equals(access.eligible(player))) connected(player);
        }
    }

    void decline(C player) {
        var match = access.eligible(player);
        if (match != null) assignments.put(access.id(player), new Assignment<>(player, match, State.DECLINED, 0, 0));
    }

    void disconnected(C player) {
        assignments.computeIfPresent(access.id(player), (id, assignment) -> assignment.player() == player ? null : assignment);
    }

    void replaced(C previous, C replacement) {
        var id = access.id(previous);
        var assignment = assignments.get(id);
        if (assignment == null || assignment.player() != previous) return;
        if (assignment.state() == State.DECLINED) {
            assignments.put(id, new Assignment<>(replacement, assignment.match(), State.DECLINED, 0, 0));
        } else {
            assignments.remove(id);
        }
    }

    void tick(long tick) {
        int budget = 4;
        var iterator = assignments.entrySet().iterator();
        while (iterator.hasNext()) {
            var entry = iterator.next();
            var assignment = entry.getValue();
            var player = assignment.player();
            if (!assignment.match().equals(access.eligible(player))) { iterator.remove(); continue; }
            if ((assignment.state() != State.PENDING && assignment.state() != State.PRESENTING)
                    || assignment.due() > tick || budget-- <= 0) continue;
            UUID id = access.id(player);
            if (assignment.state() == State.PRESENTING) {
                publish(entry, tick);
                continue;
            }
            if (access.blocked(id)) {
                entry.setValue(new Assignment<>(player, assignment.match(), State.PENDING, tick + 40, assignment.failures()));
                continue;
            }
            try {
                if (!access.observing(player, assignment.match())) access.enter(player);
                entry.setValue(new Assignment<>(player, assignment.match(), State.PRESENTING, 0, 0));
            } catch (RuntimeException failure) {
                int failures = assignment.failures() + 1;
                entry.setValue(new Assignment<>(player, assignment.match(), State.PENDING,
                    tick + Math.min(1200, 40L << Math.min(5, failures - 1)), failures));
                if (failures == 1 || failures % 100 == 0)
                    net.methanium.veiled.Veiled.LOGGER.warn("Automatic observer placement failed for {}", id, failure);
                continue;
            }
            publish(entry, tick);
        }
    }

    private void publish(java.util.Map.Entry<UUID, Assignment<C>> entry, long tick) {
        var assignment = entry.getValue();
        try {
            access.publish(assignment.player());
            entry.setValue(new Assignment<>(assignment.player(), assignment.match(), State.ENTERED, 0, 0));
        } catch (RuntimeException failure) {
            int failures = assignment.failures() + 1;
            entry.setValue(new Assignment<>(assignment.player(), assignment.match(), State.PRESENTING,
                tick + Math.min(1200, 40L << Math.min(5, failures - 1)), failures));
            if (failures == 1 || failures % 100 == 0)
                net.methanium.veiled.Veiled.LOGGER.warn("Automatic observer presentation failed for {}", entry.getKey(), failure);
        }
    }

}

record PrivateMatchObserverAdapter(net.minecraft.server.MinecraftServer server,
        net.methanium.veiled.server.lifecycle.MatchRuntimeOwner runtime,
        net.methanium.veiled.server.lifecycle.MatchRuntimeOwner.Access matchAccess,
        java.util.function.BooleanSupplier stopping, boolean hosted,
        net.methanium.veiled.server.observer.ObserverCoordinator observer,
        net.methanium.veiled.server.audience.MatchAudienceService audience,
        net.methanium.veiled.map.authoring.MapAdministrationService mapAdmin,
        net.methanium.veiled.map.runtime.MapEditorWorldController editorWorlds,
        MapPreviewCoordinator previews, WaitingRoomCoordinator room)
        implements PrivateMatchObserverPlacement.Access<ServerPlayer> {
    @Override public List<ServerPlayer> connected() { return server.getPlayerList().getPlayers(); }
    @Override public UUID id(ServerPlayer player) { return player.getUUID(); }
    @Override public UUID eligible(ServerPlayer player) {
        var active = matchAccess.session();
        if (!hosted || stopping.getAsBoolean() || runtime.pending() != null
                || !matchAccess.healthy(active) || player.isRemoved()
                || !((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess) player.connection)
                    .veiled$connection().isConnected()
                || server.getPlayerList().getPlayer(player.getUUID()) != player
                || active.findPlayer(player.getUUID()) != null) return null;
        return active.matchId().value();
    }
    @Override public boolean blocked(UUID id) {
        return observer.pendingEvacuation(id) || mapAdmin.hasActiveSession(id)
            || editorWorlds.hasPendingPreparation(id) || previews.hasMapPreview(id);
    }
    @Override public boolean observing(ServerPlayer player, UUID match) {
        return audience.find(player.getUUID()).filter(entry -> entry.matchId().value().equals(match)).isPresent()
            && player.level() == runtime.active().runtimeMap().level();
    }
    @Override public void enter(ServerPlayer player) { observer.observe(player, ObserverMode.NORMAL); }
    @Override public void publish(ServerPlayer player) {
        room.publish(player);
        observer.resynchronize(player);
    }
}
