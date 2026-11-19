package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import java.util.*;
import net.methanium.veiled.network.payload.setup.room.RoomViewPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.minecraft.server.level.ServerPlayer;

public final class WaitingRoomCoordinator {
    private final GameManager manager;
    private final UUID epoch = UUID.randomUUID();
    private record ActiveConnection(ServerPlayer player, UUID match) {}
    private final Map<UUID, ActiveConnection> activePlayers = new HashMap<>();
    private final Set<UUID> placed = new HashSet<>();
    private final Set<UUID> transitioning = new HashSet<>();
    private final Map<UUID, RoomView> delivered = new HashMap<>();
    private final Set<UUID> setupBaselines = new HashSet<>();
    private final Map<UUID, Long> sent = new HashMap<>(), retry = new HashMap<>();
    private List<LobbyParticipantView> roster = List.of();
    private List<net.methanium.veiled.map.model.MapDefinition> maps = List.of();
    private List<net.methanium.veiled.config.presets.MatchPreset> presets = List.of();
    private long rosterRevision, editorRevision, roomRevision;
    private long publicRulesRevision, lastDocumentRevision = -1;
    private String rulesMap;
    private long waitingCycle,selectionRevision,selectedMetadata=-1;
    private net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection selectedRelease;
    private boolean consumedReadiness;
    private final Map<UUID, ReadyToken> readiness = new HashMap<>();
    net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload setReady(ServerPlayer actor, net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload request) {
        refreshContext();
        var current = currentReadyToken();
        var status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED;
        if (!request.token().equals(current)) status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.CONTEXT_CHANGED;
        else if (!manager.isWaitingOperational() || consumedReadiness || manager.server.getPlayerList().getPlayer(actor.getUUID())!=actor
                || !((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess)actor.connection).veiled$connection().isConnected()
                || !safelyWaiting(actor.getUUID()) || roster.stream().noneMatch(player -> player.playerId().equals(actor.getUUID()) && player.included() && player.online()))
            status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.NOT_WAITING_PARTICIPANT;
        if (status!=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED)
            return new net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload(request.operationId(),current,status,readiness.containsKey(actor.getUUID()));
        if (request.ready()) readiness.put(actor.getUUID(), current); else readiness.remove(actor.getUUID());
        return new net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload(request.operationId(),current,status,request.ready());
    }
    public void publishReady(ServerPlayer actor, net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload request) {
        var result = setReady(actor, request);
        publish(actor);
        manager.packetSender.send(actor, result);
    }
    void consumeReadiness() { readiness.clear(); consumedReadiness=true; }
    private ReadyToken currentReadyToken() { return new ReadyToken(epoch,waitingCycle,selectionRevision,publicRulesRevision,rosterRevision); }

    WaitingRoomCoordinator(GameManager manager) { this.manager = manager; }
    UUID epoch() { return epoch; }
    long editorRevision() { refreshContext(); return editorRevision; }
    long rosterRevision() { refreshContext(); return rosterRevision; }
    void beginWaitingPlacement(UUID player) { activePlayers.remove(player); placed.remove(player); readiness.remove(player); transitioning.add(player); manager.waitingVoice.refresh(); }
    void waitingPlacementSucceeded(UUID player) { placed.add(player); transitioning.remove(player); manager.waitingVoice.refresh(); }
    void activated(UUID player, UUID match) {
        var online = manager.server.getPlayerList().getPlayer(player);
        activePlayers.put(player, new ActiveConnection(online, match)); placed.remove(player); transitioning.remove(player);
        readiness.remove(player);
        if (online != null) online.setNoGravity(false);
        manager.waitingVoice.refresh();
    }
    boolean active(UUID player) {
        var session = manager.session();
        var connection = activePlayers.get(player);
        return !transitioning.contains(player) && session != null && manager.matchMutationsAllowed(session)
            && (connection != null && connection.player() == manager.server.getPlayerList().getPlayer(player) && session.matchId().value().equals(connection.match())
                || manager.observers().observing(player) && !manager.observerLifecycle().pendingEvacuation(player));
    }
    boolean safelyWaiting(UUID player) {
        var session = manager.session();
        return placed.contains(player) && !transitioning.contains(player) && !active(player)
            && (session == null || session.findPlayer(player) == null);
    }
    void observerActivated(ServerPlayer player) { transitioning.remove(player.getUUID()); placed.remove(player.getUUID()); readiness.remove(player.getUUID()); player.setNoGravity(false); manager.waitingVoice.refresh(); }
    void enforceWaiting() {
        if (!manager.installedSources()) return;
        for (var player : manager.server.getPlayerList().getPlayers()) {
            if (!manager.privateWaitingRestricted(player)) continue;
            player.stopRiding();
            player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            player.setNoGravity(true);
            player.connection.resetFlyingTicks();
            var pending = manager.matchRuntime.pending();
            if (pending != null && pending.participants().contains(player.getUUID())) continue;
            var session = manager.session();
            if (manager.shutdownCoordinator().terminationStatus().isPresent() && session != null
                    && (session.findPlayer(player.getUUID()) != null || manager.observers().observing(player.getUUID()))) continue;
            var anchor = manager.worldHost.waitingAnchor();
            if (!placed.contains(player.getUUID()) || player.level() != anchor.level()) {
                manager.connections.prepareWaitingPlayer(player);
            } else {
                var p = anchor.position();
                if (player.position().distanceToSqr(new net.minecraft.world.phys.Vec3(p.x(), p.y(), p.z())) > .0025)
                    MinecraftPlayerAdapter.teleport(player, anchor.level(), p);
            }
        }
    }
    void disconnected(UUID player) {
        activePlayers.remove(player); placed.remove(player); transitioning.remove(player); readiness.remove(player); delivered.remove(player); sent.remove(player); retry.remove(player); setupBaselines.remove(player);
        manager.waitingVoice.refresh();
    }

    private void refreshContext() {
        long document = manager.configuration.waitingReferenceRevision();
        String mapId = manager.configuration().waitingConfig().mapId();
        var map=manager.matchMapSources().matchMap(mapId);
        long metadata=map==null?-1:map.revision();
        var release=manager.installedSources()?manager.hostedSelection():null;
        boolean selectionChanged=!Objects.equals(mapId,rulesMap) || metadata!=selectedMetadata || !Objects.equals(release,selectedRelease);
        if (selectionChanged) {
            selectionRevision = manager.hostedMaps == null ? selectionRevision + 1 : manager.hostedMaps.snapshot().selectionRevision();
            selectedMetadata=metadata; selectedRelease=release;
        }
        if (document != lastDocumentRevision || selectionChanged) {
            lastDocumentRevision = document; rulesMap = mapId; publicRulesRevision++;
        }
        if (consumedReadiness && manager.isWaitingOperational()) { waitingCycle++; consumedReadiness=false; }
        var next = manager.connections().waitingPlayerStatuses().stream().map(p ->
            new LobbyParticipantView(p.playerId(), p.name(), p.state(), p.online(), p.included())).toList();
        if (!next.stream().filter(LobbyParticipantView::included).map(LobbyParticipantView::playerId).toList()
                .equals(roster.stream().filter(LobbyParticipantView::included).map(LobbyParticipantView::playerId).toList())) rosterRevision++;
        roster = next;
        var token = currentReadyToken();
        readiness.values().removeIf(previous -> !previous.equals(token));
        var nextMaps = List.copyOf(manager.matchMapSources().matchMaps());
        var nextPresets = List.copyOf(manager.matchPresets.all());
        if (!nextMaps.equals(maps) || !nextPresets.equals(presets)) {
            maps = nextMaps; presets = nextPresets; editorRevision++;
        }
    }

    private RoomStage stage() {
        if (manager.stopping()) return RoomStage.CLOSING;
        if (manager.shutdownCoordinator().terminationStatus().isPresent()) return RoomStage.RETURNING;
        if (manager.shutdown.pendingFailedStartCleanup != null) return RoomStage.RECOVERING;
        if (manager.matchRuntime.pending() != null) return RoomStage.PREPARING;
        if (manager.session() != null) return RoomStage.MATCH_ACTIVE;
        return RoomStage.WAITING;
    }

    RoomView view(ServerPlayer player) {
        refreshContext();
        var stage = stage();
        var active = manager.session();
        UUID match = active == null ? null : active.matchId().value();
        var surface = manager.installedSources() ? PlayerSurface.PRIVATE_ROOM : PlayerSurface.PUBLIC_LOBBY;
        if (match != null && manager.matchMutationsAllowed(active)) {
            if (active(player.getUUID()) && activePlayers.containsKey(player.getUUID())) surface = PlayerSurface.ACTIVE_PARTICIPANT;
            else if (active(player.getUUID()) && manager.observers().observing(player.getUUID()) && manager.isActiveMatchLevel(player.level()))
                surface = PlayerSurface.ACTIVE_OBSERVER;
        }
        var pending = manager.matchRuntime.pending();
        if (pending != null && pending.participants().contains(player.getUUID())) surface = PlayerSurface.PREPARING_MATCH;
        boolean edit = manager.setupAccess().canOpenLobbySetup(player);
        boolean ready = manager.setupAccess().administrationAvailability(null).canStartMatch();
        String blocker=manager.configuration().waitingConfig().mapId()==null || manager.matchMapSources().matchMap(manager.configuration().waitingConfig().mapId())==null
            ? "screen.veiled.room.start_missing_map" : manager.hostedMaps!=null && manager.hostedMaps.startBlocked()
            ? "screen.veiled.room.start_selecting" : stage==RoomStage.RECOVERING || stage==RoomStage.RETURNING || stage==RoomStage.CLOSING
            ? "screen.veiled.room.start_cleanup" : "error.veiled.match.start_blocked";
        var capabilities = new SetupCapabilities(true, edit, edit && ready,
            manager.installedSources() && manager.hostedOwner().equals(player.getUUID()));
        UUID result = manager.lastReferenceMatchId();
        return new RoomView(epoch, 0, manager.installedSources() ? WaitingMode.PRIVATE_ROOM : WaitingMode.PUBLIC_LOBBY,
            stage, surface, capabilities, manager.configuration.waitingConfigRevision(), editorRevision, rosterRevision,
            publicRulesRevision, roster.stream().map(p -> new RoomPlayerView(p.playerId(), p.name(), p.state(), p.online(), p.included(),
                safelyWaiting(p.playerId()) && (pending == null || !pending.participants().contains(p.playerId())), (readiness.containsKey(p.playerId()) || manager.installedSources() && manager.hostedOwner().equals(p.playerId())))).toList(),
            new RoomStartStatus(ready, ready ? List.of() : List.of(blocker)), match, result,waitingCycle,selectionRevision, net.methanium.veiled.server.hosting.RelayBindings.code(manager.server));
    }

    void publish(ServerPlayer player) {
        long tick = manager.server.getTickCount(); UUID id = player.getUUID();
        var candidate = view(player);
        var previous = delivered.get(id);
        if (candidate.capabilities().editSetup() && (previous == null || !previous.capabilities().editSetup())) setupBaselines.add(id);
        if (!candidate.capabilities().editSetup()) setupBaselines.remove(id);
        boolean changed = previous == null || !withRevision(previous, 0).equals(candidate);
        if (!changed && !setupBaselines.contains(id) && tick - sent.getOrDefault(id, Long.MIN_VALUE / 2) < 100) return;
        if (tick < retry.getOrDefault(id, Long.MIN_VALUE)) return;
        var outgoing = changed ? withRevision(candidate, ++roomRevision) : previous;
        try {
            manager.packetSender.send(player, new RoomViewPayload(outgoing));
            delivered.put(id, outgoing); sent.put(id, tick); retry.remove(id);
            if (setupBaselines.contains(id)) {
                manager.configuration.publishSetupBaseline(player);
                setupBaselines.remove(id);
            }
        } catch (RuntimeException failure) {
            retry.put(id, tick + 20);
            net.methanium.veiled.Veiled.LOGGER.warn("Room projection delivery failed for {}", id, failure);
            throw failure;
        }
    }

    private static RoomView withRevision(RoomView v, long revision) {
        return new RoomView(v.roomEpoch(), revision, v.mode(), v.stage(), v.surface(), v.capabilities(), v.configRevision(),
            v.editorContextRevision(), v.rosterRevision(), v.publicRulesRevision(), v.players(), v.startStatus(), v.matchId(), v.resultMatchId(),v.waitingCycle(),v.selectionRevision(),v.joinCode());
    }
}
