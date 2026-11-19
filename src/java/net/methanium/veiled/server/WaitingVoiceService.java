package net.methanium.veiled.server;

import de.maxhenkel.voicechat.api.*;
import java.util.*;
import net.methanium.veiled.infrastructure.voice.RoomVoiceRoutingSnapshot;
import net.methanium.veiled.infrastructure.voice.VeiledVoiceRouting;

final class WaitingVoiceService {
    private final net.minecraft.server.MinecraftServer server;
    private final boolean hosted;
    private final WaitingRoomCoordinator room;
    private final java.util.function.Predicate<UUID> pendingParticipant;
    private final java.util.function.Predicate<UUID> pendingEvacuation;
    private final UUID groupId = UUID.randomUUID();
    private VoicechatServerApi api;
    private Group group;
    private Set<UUID> previousMembers = Set.of();
    private boolean closing;
    private long retryAfter;
    WaitingVoiceService(net.minecraft.server.MinecraftServer server, boolean hosted, WaitingRoomCoordinator room,
            java.util.function.Predicate<UUID> pendingParticipant, java.util.function.Predicate<UUID> pendingEvacuation) {
        this.server = server; this.hosted = hosted; this.room = room;
        this.pendingParticipant = pendingParticipant; this.pendingEvacuation = pendingEvacuation;
    }
    void bind(VoicechatServerApi incoming) {
        if (closing || !hosted) return;
        if (api != null && api != incoming) throw new IllegalStateException("Waiting voice API changed within a room lifetime");
        api = incoming;
        retryAfter = 0;
        refresh();
    }
    void refresh() {
        if (!hosted) return;
        var waiting = new HashSet<UUID>(); var match = new HashSet<UUID>();
        for (var p : server.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            if (room.active(id)) match.add(id);
            else if (!closing && room.safelyWaiting(id)
                    && !pendingParticipant.test(id)
                    && !pendingEvacuation.test(id)) waiting.add(id);
        }
        var snapshot = new RoomVoiceRoutingSnapshot(room.epoch(), groupId,
            closing ? Set.of() : waiting, closing ? Set.of() : match, closing, api);
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).room(snapshot);
        long tick = server.getTickCount();
        if (api == null || tick < retryAfter) return;
        boolean success = true;
        try {
            if (group != null && api.getGroup(groupId) == null) group = null;
            if (!closing && group == null) {
                var created = api.groupBuilder().setId(groupId).setName("Veiled waiting")
                    .setType(Group.Type.ISOLATED).setHidden(true).setPersistent(true).build();
                if (api.getGroup(groupId) == null) throw new IllegalStateException("Waiting voice group creation was rejected");
                group = created;
            }
            var ids = new HashSet<>(previousMembers);
            for (var player : server.getPlayerList().getPlayers()) ids.add(player.getUUID());
            ids.addAll(waiting);
            for (var id : ids) {
                var connection = api.getConnectionOf(id);
                if (connection == null) continue;
                UUID actual = connection.getGroup() == null ? null : connection.getGroup().getId();
                Group desired = !closing && waiting.contains(id) ? group : null;
                UUID desiredId = desired == null ? null : desired.getId();
                if (!Objects.equals(actual, desiredId)) {
                    connection.setGroup(desired);
                    var fresh = api.getConnectionOf(id);
                    UUID verified = fresh == null || fresh.getGroup() == null ? null : fresh.getGroup().getId();
                    if (!Objects.equals(verified, desiredId)) success = false;
                }
            }
            if (success) previousMembers = Set.copyOf(waiting);
            if (closing && group != null && api.removeGroup(groupId)) group = null;
            if (closing && group != null) success = false;
        } catch (RuntimeException failure) {
            success = false;
            net.methanium.veiled.Veiled.LOGGER.warn("Waiting voice reconciliation will retry for room {}", room.epoch(), failure);
        }
        retryAfter = tick + 20;
    }
    boolean handoffReady(Collection<UUID> players) {
        refresh();
        if (api == null) return true;
        for (UUID id : players) {
            var connection = api.getConnectionOf(id);
            if (connection != null && connection.isConnected() && connection.getGroup() != null) return false;
        }
        return true;
    }
    void close() {
        closing = true; retryAfter = 0; refresh();
        if (group != null) throw new IllegalStateException("Waiting voice group cleanup remains pending for room " + room.epoch());
    }
}
