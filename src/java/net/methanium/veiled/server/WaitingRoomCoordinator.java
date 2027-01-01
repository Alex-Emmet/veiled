package net.methanium.veiled.server;

import net.methanium.veiled.server.connection.*;

import java.util.*;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.server.setup.SetupProjectionBuilder;
import net.methanium.veiled.network.payload.setup.room.RoomViewPayload;
import net.methanium.veiled.network.payload.setup.room.RoomRosterPayload;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.methanium.veiled.server.lobby.LobbyAdministrationService;
import net.methanium.veiled.server.lobby.LobbyAvailability;
import net.minecraft.server.level.ServerPlayer;

public final class WaitingRoomCoordinator {
    private WaitingRoomPorts.Ports ports;
    private final UUID epoch = UUID.randomUUID();
    private record ActiveConnection(ServerPlayer player, UUID match) {}
    private final Map<UUID, ActiveConnection> activePlayers = new HashMap<>();
    private final Map<UUID, ServerPlayer> placed = new HashMap<>();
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
    private record RosterRows(List<RoomPlayerView> players, Map<UUID, RoomPlayerView> byId, RoomRosterView summary) {
        static RosterRows create(long revision, List<RoomPlayerView> players) {
            var byId = new HashMap<UUID, RoomPlayerView>();
            for (var row : players) byId.put(row.playerId(), row);
            return new RosterRows(players, Map.copyOf(byId), RoomRosterView.summarize(revision, players));
        }
    }
    private RosterRows projectedRoster = RosterRows.create(0, List.of());
    private record RosterPageJob(UUID peer, int offset) {}
    private record SharedRoom(RoomStage stage, RosterRows roster, RoomStartStatus start,
            UUID matchId, UUID resultMatchId, long configRevision, long preferenceRevision,
            String joinCode, LobbyAvailability lobbyAvailability, PrivateRoomView privateRoom) {}
    private SharedRoom shared;
    private int sharedTick;
    private record ReadyChange(net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload reply, boolean changed) {}

    net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload setReady(ServerPlayer actor,
            net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload request) {
        return changeReady(actor, request).reply();
    }

    private ReadyChange changeReady(ServerPlayer actor, net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload request) {
        refreshContext();
        var current = currentReadyToken();
        var status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED;
        if (!request.token().equals(current)) status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.CONTEXT_CHANGED;
        else if (ports.match().stopping() || !ports.match().waiting() || consumedReadiness
                || actor.getUUID().equals(ports.match().owner()) || ports.match().server().getPlayerList().getPlayer(actor.getUUID())!=actor
                || !((net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess)actor.connection).veiled$connection().isConnected()
                || !safelyWaiting(actor.getUUID()) || roster.stream().noneMatch(player -> player.playerId().equals(actor.getUUID()) && player.included() && player.online()))
            status=net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.NOT_WAITING_PARTICIPANT;
        boolean wasReady = current.equals(readiness.get(actor.getUUID()));
        boolean accepted = status == net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED;
        boolean changed = accepted && wasReady != request.ready();
        if (changed) {
            if (request.ready()) readiness.put(actor.getUUID(), current);
            else readiness.remove(actor.getUUID());
            shared = null;
        }

        var reply = new net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload(
            request.operationId(), current, status, accepted ? request.ready() : wasReady);
        return new ReadyChange(reply, changed);
    }

    public void publishReady(ServerPlayer actor, net.methanium.veiled.network.payload.setup.room.SetRoomReadyPayload request) {
        var result = changeReady(actor, request);
        if (result.changed() || result.reply().status() != net.methanium.veiled.network.payload.setup.room.RoomReadyResultPayload.Status.ACCEPTED) {
            publish(actor);
        }
        ports.delivery().packets().send(actor, result.reply());
    }
    void consumeReadiness() { readiness.clear(); consumedReadiness=true; shared = null; }
    private ReadyToken currentReadyToken() { return new ReadyToken(epoch,waitingCycle,selectionRevision,publicRulesRevision,rosterRevision); }

    WaitingRoomCoordinator() {}

    public LobbyAdministrationService lobbyAdministration() { return ports.lobby().administration(); }

    public void refreshLobbyStatus(ServerPlayer player) {
        shared = null;
        publish(player);
    }

    void bind(WaitingRoomPorts.Ports ports) {
        if (this.ports != null) throw new IllegalStateException("Waiting room services already bound");
        this.ports = java.util.Objects.requireNonNull(ports);
    }
    UUID epoch() { return epoch; }
    long editorRevision() { refreshContext(); return editorRevision; }
    long rosterRevision() { refreshContext(); return rosterRevision; }
    void beginWaitingPlacement(UUID player) {
        activePlayers.remove(player); placed.remove(player); readiness.remove(player); transitioning.add(player);
        shared = null;
        ports.delivery().voice().refresh();
    }
    void waitingPlacementSucceeded(UUID player) {
        var connection = ports.match().server().getPlayerList().getPlayer(player);
        if (connection == null) return;
        placed.put(player, connection);
        transitioning.remove(player);
        shared = null;
        ports.delivery().voice().refresh();
    }
    void activated(UUID player, UUID match) {
        var online = ports.match().server().getPlayerList().getPlayer(player);
        if (online != null) online.setNoGravity(false);
        installActiveConnection(player, online, match);
        ports.delivery().voice().refresh();
    }

    void installActiveConnection(UUID player, ServerPlayer online, UUID match) {
        activePlayers.put(player, new ActiveConnection(online, match)); placed.remove(player); transitioning.remove(player);
        readiness.remove(player);
        shared = null;
    }

    void notifyStartCancelled(UUID initiator, String stage) {
        if (initiator == null) return;
        var player = ports.match().server().getPlayerList().getPlayer(initiator);
        if (player == null) return;
        var reopen = net.minecraft.network.chat.Component.translatable("screen.veiled.setup.reopen")
            .withStyle(style -> style.withColor(net.minecraft.ChatFormatting.AQUA).withUnderlined(true)
                .withClickEvent(new net.minecraft.network.chat.ClickEvent.RunCommand("/veiled match setup")));
        player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("command.veiled.match.preparation_cancelled", stage)
            .append(" ").append(reopen));
    }
    boolean active(UUID player) {
        var session = ports.match().session();
        var connection = activePlayers.get(player);
        return !transitioning.contains(player) && session != null && ports.match().healthy(session)
            && (connection != null && connection.player() == ports.match().server().getPlayerList().getPlayer(player) && session.matchId().value().equals(connection.match())
                || ports.match().observers().observing(player) && !ports.match().observerLifecycle().pendingEvacuation(player));
    }
    boolean safelyWaiting(UUID player) {
        var session = ports.match().session();
        var connection = placed.get(player);
        return connection != null && ports.match().server().getPlayerList().getPlayer(player) == connection
            && !transitioning.contains(player) && !active(player)
            && (session == null || session.findPlayer(player) == null);
    }
    void observerActivated(ServerPlayer player) {
        transitioning.remove(player.getUUID()); placed.remove(player.getUUID()); readiness.remove(player.getUUID());
        shared = null;
        player.setNoGravity(false);
        ports.delivery().voice().refresh();
    }
    void enforceWaiting() {
        if (!ports.match().hosted()) return;
        for (var player : ports.match().server().getPlayerList().getPlayers()) {
            if (!ports.match().restricted(player)) continue;
            player.stopRiding();
            player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
            player.setNoGravity(true);
            player.connection.resetFlyingTicks();
            var pending = ports.match().pending();
            if (pending != null && pending.participants().contains(player.getUUID())) continue;
            var session = ports.match().session();
            if (ports.match().terminating() && session != null
                    && (session.findPlayer(player.getUUID()) != null || ports.match().observers().observing(player.getUUID()))) continue;
            var anchor = ports.match().waitingAnchor();
            if (placed.get(player.getUUID()) != player || player.level() != anchor.level()) {
                ports.setup().connections().prepareWaitingPlayer(player);
            } else {
                var p = anchor.position();
                if (player.position().distanceToSqr(new net.minecraft.world.phys.Vec3(p.x(), p.y(), p.z())) > .0025)
                    MinecraftPlayerAdapter.teleport(player, anchor.level(), p);
            }
        }
    }
    void disconnected(UUID player) {
        activePlayers.remove(player); placed.remove(player); transitioning.remove(player); readiness.remove(player); delivered.remove(player); sent.remove(player); retry.remove(player); setupBaselines.remove(player);
        shared = null;
        ports.lobby().administration().disconnected(player);
        ports.delivery().voice().refresh();
    }

    void invalidateProjection() { shared = null; }

    private void refreshContext() {
        long document = ports.setup().configuration().waitingReferenceRevision();
        String mapId = ports.setup().configuration().waitingConfig().mapId();
        var map=ports.setup().maps().matchMap(mapId);
        long metadata=map==null?-1:map.revision();
        var release=ports.match().hosted()?ports.setup().hostedSelection():null;
        boolean selectionChanged=!Objects.equals(mapId,rulesMap) || metadata!=selectedMetadata || !Objects.equals(release,selectedRelease);
        if (selectionChanged) {
            selectionRevision = ports.setup().hostedMaps() == null ? selectionRevision + 1 : ports.setup().hostedMaps().snapshot().selectionRevision();
            selectedMetadata=metadata; selectedRelease=release;
        }
        if (document != lastDocumentRevision || selectionChanged) {
            lastDocumentRevision = document; rulesMap = mapId; publicRulesRevision++;
        }
        if (consumedReadiness && ports.match().waiting()) { waitingCycle++; consumedReadiness=false; }
        var next = ports.setup().connections().waitingPlayerStatuses().stream().map(p ->
            new LobbyParticipantView(p.playerId(), p.name(), p.state(), p.online(), p.included())).toList();
        if (!includedIds(next).equals(includedIds(roster))) rosterRevision++;
        roster = next;
        var token = currentReadyToken();
        readiness.values().removeIf(previous -> !previous.equals(token));
        var nextMaps = List.copyOf(ports.setup().maps().matchMaps());
        var nextPresets = List.copyOf(ports.setup().presets().all());
        if (!nextMaps.equals(maps) || !nextPresets.equals(presets)) {
            maps = nextMaps; presets = nextPresets; editorRevision++;
        }
    }

    private static Set<UUID> includedIds(List<LobbyParticipantView> players) {
        return players.stream().filter(LobbyParticipantView::included).map(LobbyParticipantView::playerId)
            .collect(java.util.stream.Collectors.toSet());
    }

    private RoomStage stage() {
        if (ports.match().stopping()) return RoomStage.CLOSING;
        if (ports.match().terminating()) return RoomStage.RETURNING;
        if (ports.match().recovering()) return RoomStage.RECOVERING;
        if (ports.match().pending() != null) return RoomStage.PREPARING;
        if (ports.match().session() != null) return RoomStage.MATCH_ACTIVE;
        return RoomStage.WAITING;
    }

    RoomView view(ServerPlayer player) {
        return view(player, projectShared());
    }

    public void requestRoster(ServerPlayer player, RoomRosterPayload.Request request) {
        var cursor = request.cursor();
        if (!epoch.equals(cursor.epoch()) || !ports.match().server().isSameThread()
                || ports.match().server().getPlayerList().getPlayer(player.getUUID()) != player) return;
        var sentView = delivered.get(player.getUUID());
        if (sentView == null || sentView.roster().revision() != cursor.revision() || cursor.offset() >= sentView.roster().size()) return;
        var key = new RosterPageJob(player.getUUID(), cursor.offset());
        ports.delivery().assets().offer(key, player, () -> 8192, sender -> {
            var current = sharedForTick().roster();
            if (current.summary().revision() != cursor.revision()) return false;
            int end = cursor.offset() + Math.min(RoomProtocolLimits.ROSTER_PAGE_SIZE, current.players().size() - cursor.offset());
            sender.send(new RoomRosterPayload.Page(cursor, current.players().subList(cursor.offset(), end)));
            return false;
        });
    }

    private SharedRoom projectShared() {
        refreshContext();
        var stage = stage();
        var active = ports.match().session();
        UUID match = active == null ? null : active.matchId().value();
        var pending = ports.match().pending();
        var server = ports.match().server();
        var lobby = ports.lobby();
        var lobbyAvailability = ports.match().hosted() ? null : lobby.availability();
        var players = roster.stream().map(row -> {
            var id = row.playerId();
            var connection = server.getPlayerList().getPlayer(id);
            LobbyPresence presence = LobbyPresence.TRANSITIONING;
            if (connection == null) presence = LobbyPresence.OFFLINE;
            else if (pending != null && pending.participants().contains(id)) presence = LobbyPresence.TRANSITIONING;
            else if (active(id)) presence = activePlayers.containsKey(id)
                ? LobbyPresence.MATCH_PARTICIPANT : LobbyPresence.MATCH_OBSERVER;
            else if (safelyWaiting(id)) presence = LobbyPresence.PRIVATE_WAITING;
            else if (lobby.editor(id)) presence = LobbyPresence.EDITOR;
            else if (lobby.preview(id)) presence = LobbyPresence.PREVIEW;
            else if (lobby.inPublicLobby(connection)) presence = LobbyPresence.PUBLIC_LOBBY;
            else if (lobby.inRecovery(connection)) presence = LobbyPresence.RECOVERY;
            else if (lobby.isFallbackWaiting(connection)) presence = LobbyPresence.FALLBACK_WAITING;
            boolean canSet = presence == LobbyPresence.PRIVATE_WAITING && row.included()
                && stage == RoomStage.WAITING && !consumedReadiness;
            boolean ready = canSet && (readiness.containsKey(id) || id.equals(ports.match().owner()));
            return new RoomPlayerView(id, row.name(), row.state(), row.online(), row.included(), presence,
                canSet ? ready ? ReadyState.READY : ReadyState.NOT_READY : ReadyState.UNAVAILABLE,
                canSet && !id.equals(ports.match().owner()));
        }).toList();
        if (!projectedRoster.players().equals(players)) {
            projectedRoster = RosterRows.create(Math.incrementExact(projectedRoster.summary().revision()), players);
        }
        var assessment = ports.setup().availability().startAssessment();
        boolean ready = assessment.stream().noneMatch(issue -> issue.severity() == IssueSeverity.ERROR);
        var issues = new ArrayList<>(assessment.stream().filter(issue -> switch (issue.code()) {
            case "map.selection.missing", "map.capacity.players", "game.cleanup.pending", "game.cleanup.capacity", "game.start.pending",
                "game.setup.saving", "game.setup.storage_uncertain", "game.start.unavailable",
                "room.tutorial.pending", "room.tutorial.invalid",
                "room.tutorial.unavailable" -> true;
            default -> false;
        }).map(SetupProjectionBuilder::projectIssue).toList());
        if (!ready && issues.isEmpty()) issues.add(SetupProjectionBuilder.projectIssue(new ValidationIssue(
            IssueSeverity.ERROR, "game.start.unavailable", "runtime", List.of())));
        return new SharedRoom(stage, projectedRoster, new RoomStartStatus(ready, issues), match,
            ports.match().referenceMatch(), ports.setup().configuration().waitingConfigRevision(),
            ports.setup().connections().preferenceRevision(), net.methanium.veiled.server.hosting.RelayBindings.code(server),
            lobbyAvailability, ports.match().hosted() ? privateRoom() : null);
    }

    private PrivateRoomView privateRoom() {
        var owner = ports.match().owner();
        var map = ports.setup().maps().matchMap(ports.setup().configuration().waitingConfig().mapId());
        return new PrivateRoomView(owner, ports.setup().connections().knownPlayerName(owner),
            map == null ? "" : map.displayName(), map == null ? 0 : map.playerSlots().size());
    }

    private RoomView view(ServerPlayer player, SharedRoom room) {
        var active = ports.match().session();
        UUID match = room.matchId();
        var surface = ports.match().hosted() ? PlayerSurface.PRIVATE_ROOM : PlayerSurface.PUBLIC_LOBBY;
        if (match != null && ports.match().healthy(active)) {
            if (active(player.getUUID()) && activePlayers.containsKey(player.getUUID())) surface = PlayerSurface.ACTIVE_PARTICIPANT;
            else if (active(player.getUUID()) && ports.match().observers().observing(player.getUUID()) && ports.match().activeLevel(player.level()))
                surface = PlayerSurface.ACTIVE_OBSERVER;
        }
        var pending = ports.match().pending();
        if (pending != null && pending.participants().contains(player.getUUID())) surface = PlayerSurface.PREPARING_MATCH;
        boolean edit = ports.setup().availability().canOpenLobbySetup(player);
        var capabilities = new SetupCapabilities(true, edit, edit && room.start().ready(),
            ports.match().hosted() && player.getUUID().equals(ports.match().owner()));
        var rosterRows = room.roster();
        var firstPage = rosterRows.players().subList(0, Math.min(RoomProtocolLimits.ROSTER_PAGE_SIZE, rosterRows.players().size()));
        return new RoomView(epoch, 0, ports.match().hosted() ? WaitingMode.PRIVATE_ROOM : WaitingMode.PUBLIC_LOBBY,
            room.stage(), surface, capabilities, room.configRevision(), editorRevision, rosterRevision, publicRulesRevision,
            firstPage, room.start(), match, room.resultMatchId(), waitingCycle, selectionRevision, room.joinCode(),
            room.preferenceRevision(), Optional.ofNullable(room.lobbyAvailability()).map(value -> ports.lobby().view(player, value)),
            rosterRows.summary().forViewer(rosterRows.byId().get(player.getUUID())), Optional.ofNullable(room.privateRoom()));
    }

    private SharedRoom sharedForTick() {
        int tick = ports.match().server().getTickCount();
        if (shared == null || sharedTick != tick) {
            shared = projectShared();
            sharedTick = tick;
        }
        return shared;
    }

    void publish(ServerPlayer player) {
        long tick = ports.match().server().getTickCount(); UUID id = player.getUUID();
        var candidate = view(player, sharedForTick());
        var previous = delivered.get(id);
        if (candidate.capabilities().editSetup() && (previous == null || !previous.capabilities().editSetup())) setupBaselines.add(id);
        if (!candidate.capabilities().editSetup()) setupBaselines.remove(id);
        boolean changed = previous == null || !withRevision(previous, 0).equals(candidate);
        if (!changed && !setupBaselines.contains(id) && tick - sent.getOrDefault(id, Long.MIN_VALUE / 2) < 100) return;
        if (tick < retry.getOrDefault(id, Long.MIN_VALUE)) return;
        var outgoing = changed ? withRevision(candidate, ++roomRevision) : previous;
        try {
            ports.delivery().packets().send(player, new RoomViewPayload(outgoing));
            delivered.put(id, outgoing); sent.put(id, tick); retry.remove(id);
            if (setupBaselines.contains(id)) {
                ports.setup().configuration().publishSetupBaseline(player);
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
            v.editorContextRevision(), v.rosterRevision(), v.publicRulesRevision(), v.players(), v.startStatus(),
            v.matchId(), v.resultMatchId(), v.waitingCycle(), v.selectionRevision(), v.joinCode(),
            v.preferenceRevision(), v.lobbyStatus(), v.roster(), v.privateRoom());
    }
}

final class WaitingRoomPorts {
    interface Match {
        net.minecraft.server.MinecraftServer server();
        net.methanium.veiled.game.session.state.GameSession session();
        boolean healthy(net.methanium.veiled.game.session.state.GameSession session);
        boolean waiting();
        boolean stopping();
        boolean hosted();
        boolean restricted(ServerPlayer player);
        boolean activeLevel(net.minecraft.world.level.Level level);
        UUID owner();
        UUID referenceMatch();
        MatchStartupCoordinator.PendingMatchStart pending();
        boolean terminating();
        boolean recovering();
        net.methanium.veiled.server.audience.MatchAudienceService observers();
        net.methanium.veiled.server.observer.ObserverCoordinator observerLifecycle();
        net.methanium.veiled.infrastructure.world.WorldLocation waitingAnchor();
    }
    interface Setup {
        WaitingConfigurationCoordinator configuration();
        PlayerConnectionCoordinator connections();
        SetupAvailabilityService availability();
        net.methanium.veiled.server.runtime.MatchMapSourceAccess maps();
        net.methanium.veiled.config.presets.MatchPresetRepository presets();
        net.methanium.veiled.server.hosting.map.HostedMapService hostedMaps();
        net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection hostedSelection();
    }
    interface Delivery {
        WaitingVoiceService voice();
        net.methanium.veiled.server.presentation.MatchPacketSender packets();
        net.methanium.veiled.server.runtime.AssetSendScheduler assets();
    }
    interface Lobby {
        LobbyAvailability availability();
        boolean inPublicLobby(ServerPlayer player);
        boolean inRecovery(ServerPlayer player);
        boolean isFallbackWaiting(ServerPlayer player);
        boolean editor(UUID player);
        boolean preview(UUID player);
        LobbyStatusView view(ServerPlayer player, LobbyAvailability availability);
        LobbyAdministrationService administration();
    }
    record Ports(Match match, Setup setup, Delivery delivery, Lobby lobby) {
        Ports {
            java.util.Objects.requireNonNull(match); java.util.Objects.requireNonNull(setup);
            java.util.Objects.requireNonNull(delivery);
            java.util.Objects.requireNonNull(lobby);
        }
    }
    private WaitingRoomPorts() {}
    static Ports assemble(net.minecraft.server.MinecraftServer server, WaitingConfigurationCoordinator configuration,
            PlayerConnectionCoordinator connections, SetupAvailabilityService availability,
            net.methanium.veiled.server.runtime.MatchMapSourceAccess maps,
            net.methanium.veiled.config.presets.MatchPresetRepository presets,
            net.methanium.veiled.server.audience.MatchAudienceService observers,
            net.methanium.veiled.server.observer.ObserverCoordinator observerLifecycle,
            java.util.function.Supplier<net.methanium.veiled.infrastructure.world.WorldLocation> waitingAnchor,
            WaitingVoiceService voice, net.methanium.veiled.server.presentation.MatchPacketSender packets,
            net.methanium.veiled.server.runtime.AssetSendScheduler assets,
            net.methanium.veiled.server.lifecycle.MatchRuntimeOwner runtime,
            net.methanium.veiled.server.lifecycle.MatchRuntimeOwner.Access matchAccess,
            WaitingRoomCoordinator room, MatchShutdownCoordinator shutdown,
            net.methanium.veiled.server.hosting.map.HostedMapService hostedMaps, boolean hosted, UUID owner,
            java.util.function.BooleanSupplier stopping, Lobby lobby) {
        Objects.requireNonNull(server); Objects.requireNonNull(configuration); Objects.requireNonNull(connections);
        Objects.requireNonNull(availability); Objects.requireNonNull(maps); Objects.requireNonNull(presets);
        Objects.requireNonNull(observers); Objects.requireNonNull(observerLifecycle); Objects.requireNonNull(waitingAnchor);
        Objects.requireNonNull(voice); Objects.requireNonNull(packets); Objects.requireNonNull(runtime);
        Objects.requireNonNull(assets);
        Objects.requireNonNull(matchAccess); Objects.requireNonNull(room); Objects.requireNonNull(shutdown);
        Objects.requireNonNull(stopping);
        if (hosted) { Objects.requireNonNull(hostedMaps); Objects.requireNonNull(owner); }
        return new Ports(new Match() {
            public net.minecraft.server.MinecraftServer server() { return server; }
            public net.methanium.veiled.game.session.state.GameSession session() { return matchAccess.session(); }
            public boolean healthy(net.methanium.veiled.game.session.state.GameSession session) { return matchAccess.healthy(session); }
            public boolean waiting() { return matchAccess.waiting(); }
            public boolean stopping() { return stopping.getAsBoolean(); }
            public boolean hosted() { return hosted; }
            public boolean restricted(ServerPlayer player) { return hosted && !room.active(player.getUUID()); }
            public boolean activeLevel(net.minecraft.world.level.Level level) { return matchAccess.activeLevel(level); }
            public UUID owner() { return owner; }
            public UUID referenceMatch() { return configuration.lastReferenceMatchId(); }
            public MatchStartupCoordinator.PendingMatchStart pending() { return runtime.pending(); }
            public boolean terminating() { return shutdown.terminationStatus().isPresent(); }
            public boolean recovering() { return shutdown.pendingFailedStartCleanup != null; }
            public net.methanium.veiled.server.audience.MatchAudienceService observers() { return observers; }
            public net.methanium.veiled.server.observer.ObserverCoordinator observerLifecycle() { return observerLifecycle; }
            public net.methanium.veiled.infrastructure.world.WorldLocation waitingAnchor() { return waitingAnchor.get(); }
        }, new Setup() {
            public WaitingConfigurationCoordinator configuration() { return configuration; }
            public PlayerConnectionCoordinator connections() { return connections; }
            public SetupAvailabilityService availability() { return availability; }
            public net.methanium.veiled.server.runtime.MatchMapSourceAccess maps() { return maps; }
            public net.methanium.veiled.config.presets.MatchPresetRepository presets() { return presets; }
            public net.methanium.veiled.server.hosting.map.HostedMapService hostedMaps() { return hostedMaps; }
            public net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection hostedSelection() { return hostedMaps.snapshot().selection(); }
        }, new Delivery() {
            public WaitingVoiceService voice() { return voice; }
            public net.methanium.veiled.server.presentation.MatchPacketSender packets() { return packets; }
            public net.methanium.veiled.server.runtime.AssetSendScheduler assets() { return assets; }
        }, lobby);
    }
}
