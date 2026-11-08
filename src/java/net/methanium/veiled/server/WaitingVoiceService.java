package net.methanium.veiled.server;

import de.maxhenkel.voicechat.api.*;
import java.util.*;
import net.methanium.veiled.voice.RoomVoiceRoutingSnapshot;
import net.methanium.veiled.voice.VeiledVoiceRouting;

final class WaitingVoiceService {
    private final GameManager manager;
    private final UUID groupId = UUID.randomUUID();
    private VoicechatServerApi api;
    private Group group;
    private Set<UUID> previousMembers = Set.of();
    private boolean closing;
    private long retryAfter;
    WaitingVoiceService(GameManager manager) { this.manager = manager; }
    void bind(VoicechatServerApi incoming) {
        if (closing || !manager.installedSources()) return;
        if (api != null && api != incoming) throw new IllegalStateException("Waiting voice API changed within a room lifetime");
        api = incoming;
        retryAfter = 0;
        refresh();
    }
    void refresh() {
        if (!manager.installedSources()) return;
        var waiting = new HashSet<UUID>(); var match = new HashSet<UUID>();
        var pending = manager.startup.pendingMatchStart;
        for (var p : manager.server.getPlayerList().getPlayers()) {
            UUID id = p.getUUID();
            if (manager.roomPresence.active(id)) match.add(id);
            else if (!closing && manager.roomPresence.safelyWaiting(id)
                    && (pending == null || !pending.participants().contains(id))
                    && !manager.observerEvacuationPending(id)) waiting.add(id);
        }
        var snapshot = new RoomVoiceRoutingSnapshot(manager.roomEpoch(), groupId,
            closing ? Set.of() : waiting, closing ? Set.of() : match, closing, api);
        VeiledVoiceRouting.publishRoom(snapshot);
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(manager.server).room(snapshot);
        long tick = manager.server.getTickCount();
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
            for (var player : manager.server.getPlayerList().getPlayers()) ids.add(player.getUUID());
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
            net.methanium.veiled.Veiled.LOGGER.warn("Waiting voice reconciliation will retry for room {}", manager.roomEpoch(), failure);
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
        if (group != null) throw new IllegalStateException("Waiting voice group cleanup remains pending for room " + manager.roomEpoch());
    }
}
