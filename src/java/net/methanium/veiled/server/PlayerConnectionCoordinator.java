package net.methanium.veiled.server;

import net.methanium.veiled.connection.JoinState;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.server.item.inventory.*;


import net.methanium.veiled.server.connection.*;
import net.methanium.veiled.server.item.*;
import net.methanium.veiled.server.runtime.*;
import net.methanium.veiled.server.setup.*;

import java.util.List;
import java.util.UUID;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.meeting.HandState;
import net.methanium.veiled.game.participant.player.GamePlayer;
import net.methanium.veiled.infrastructure.world.WorldLocation;
import net.methanium.veiled.network.payload.inventory.HandStatePayload;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.world.level.GameType;


public final class PlayerConnectionCoordinator {
    public record WaitingPlayerStatus(UUID playerId, String name, JoinState state, boolean online, boolean included) {}
    private final net.minecraft.server.MinecraftServer server;
    private final net.methanium.veiled.game.mechanics.meeting.HandStateService hands;
    private PlayerConnectionPorts.Match match;
    private PlayerConnectionPorts.Roster roster;
    private PlayerConnectionPorts.Presentation presentation;
    private LobbyRosterPersistence rosterPersistence;
    private KnownPlayerDirectory knownPlayers;
    private net.methanium.veiled.tutorial.TutorialOrchestrator tutorials;
    private final java.util.LinkedHashMap<RosterOperation, RecordedRosterOperation> rosterOperations = new java.util.LinkedHashMap<>();
    private static final int RETAINED_ROSTER_OPERATIONS = 256;
    private record RosterOperation(UUID actor, UUID operation) {}
    private record RecordedRosterOperation(String digest, java.util.concurrent.CompletableFuture<Long> completion) {}
    private PlayerConnectionPorts.Placement placement;
    private PlayerConnectionPorts.Departure departure;
    private record PendingConnection(ServerPlayer player, long due, boolean failureReported) {}
    final Map<UUID, PendingConnection> pendingConnections = new HashMap<>();
    final Set<UUID> pendingHandDownBroadcasts = new HashSet<>();

    PlayerConnectionCoordinator(net.minecraft.server.MinecraftServer server, net.methanium.veiled.game.mechanics.meeting.HandStateService hands) {
        this.server = java.util.Objects.requireNonNull(server); this.hands = java.util.Objects.requireNonNull(hands);
    }
    void bind(PlayerConnectionPorts.Inputs inputs) {
        if (match != null) throw new IllegalStateException("Connection services already bound");
        match = inputs.match(); roster = inputs.roster(); presentation = inputs.presentation();
        placement = inputs.placement(); departure = inputs.departure();
    }

    void bindTutorials(net.methanium.veiled.tutorial.TutorialOrchestrator tutorials) {
        this.tutorials = java.util.Objects.requireNonNull(tutorials);
        refreshParticipationEvidence(onlinePlayerNames());
    }

    public WaitingRoster.Snapshot requestedRosterSnapshot() { return roster.snapshot(onlinePlayerNames()); }

    void ensureParticipationEvidence() { refreshParticipationEvidence(onlinePlayerNames()); }

    private void refreshParticipationEvidence(Map<UUID, String> online) {
        if (tutorials == null) return;
        tutorials.retainRequested(roster.snapshot(online).participants());
        online.keySet().forEach(tutorials::connected);
    }

    List<String> participationEvidenceIssues(List<UUID> participants) {
        if (tutorials == null) return List.of();
        return participants.stream().map(tutorials::admissionIssue).filter(java.util.Objects::nonNull).distinct().toList();
    }

    Map<String, List<String>> affectedTutorialParticipants() {
        if (tutorials == null) return Map.of();
        var requested = requestedRosterSnapshot();
        var affected = new java.util.LinkedHashMap<String, List<String>>();
        for (var id : requested.participants()) {
            var code = tutorials.admissionIssue(id);
            if (code != null) {
                affected.computeIfAbsent(code, ignored -> new java.util.ArrayList<>())
                    .add(requested.names().getOrDefault(id, id.toString()));
            }
        }
        return affected;
    }

    boolean participationEvidenceReady() {
        return participationEvidenceIssues(requestedRosterSnapshot().participants()).isEmpty();
    }

    void requireParticipationEvidence() {
        ensureParticipationEvidence();
        var issues = participationEvidenceIssues(requestedRosterSnapshot().participants());
        if (!issues.isEmpty()) throw VeiledOperationException.translated("validation.veiled." + issues.getFirst());
    }

    private RosterStorageShutdown rosterShutdown;

    void bindRosterStorage(LobbyRosterPersistence storage, KnownPlayerDirectory directory) {
        rosterPersistence = storage;
        knownPlayers = directory;
        rosterShutdown = new RosterStorageShutdown(server, storage, directory);
    }

    RosterStorageShutdown rosterShutdown() { return rosterShutdown; }

    public boolean rosterSaving() { return rosterPersistence != null && rosterPersistence.blocksStart(); }
    public boolean rosterUncertain() { return rosterPersistence != null && rosterPersistence.uncertain(); }
    public long preferenceRevision() { return rosterPersistence.revision(); }

    public void toggleHand(UUID playerId, HandState gesture) {
        var pending = match.pending();
        if (pending != null && pending.participants().contains(playerId)) throw new GameRuleException("MATCH_STARTING");
        if (match.session() != null) {
            match.requireSession().requirePlayerInputs();
            if (!match.healthy(match.session())) throw new GameRuleException("MATCH_FAULTED");
        }
        toggleHandState(playerId, gesture);
    }

    public int waitingPlayerCount() {
        return (int) waitingPlayerStatuses().stream().filter(status -> status.online() && status.included()).count();
    }

    public void resynchronize(UUID playerId) {
        ServerPlayer player = server.getPlayerList().getPlayer(playerId);
        if (player != null) presentation.synchronizeVoice(player);
        if (player != null) presentation.sendLifecycle(player);
        if (player != null) presentation.publishBookReference(player);
        if (player != null && presentation.observing(playerId)) {
            presentation.resynchronizeObserver(player);
            return;
        }
        if (match.session() != null) {
            match.session().views().resynchronize(playerId);
            if (match.session().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
                host.resynchronizeCartography(playerId);
        }
    }

    private void toggleHandState(UUID playerId, HandState gesture) {
        if (match.session() != null) match.session().requireParticipant(playerId);
        HandState state = hands.toggle(playerId, gesture);
        broadcastHandState(playerId, state);
        if (match.session() != null) match.session().views().publishAll();
    }

    void broadcastHandState(UUID playerId, HandState state) {
        HandStatePayload payload = new HandStatePayload(playerId, state);
        for (ServerPlayer player : server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    void resetHands() {
        for (UUID playerId : hands.clearAll().keySet()) broadcastHandState(playerId, HandState.DOWN);
    }

    void synchronizeHands(ServerPlayer target) {
        for (var entry : hands.snapshot().entrySet()) {
            ServerPlayNetworking.send(target, new HandStatePayload(entry.getKey(), entry.getValue()));
        }
    }

    public List<UUID> lobbyPlayers() {
        return match.session() == null ? waitingParticipants() : match.session().players().stream().map(GamePlayer::id).toList();
    }

    public List<UUID> waitingParticipants() {
        return waitingRosterSnapshot().participants();
    }

    JoinState waitingJoinState(UUID playerId) { return roster.state(playerId); }

    public java.util.concurrent.CompletableFuture<Long> setWaitingJoinState(UUID playerId, String name, JoinState state) {
        return submitRosterOperation(playerId, playerId, name, state, UUID.randomUUID(), preferenceRevision(), false);
    }

    public java.util.concurrent.CompletableFuture<Long> setWaitingJoinState(UUID actor, UUID player, String name,
            JoinState state, UUID operationId, long expectedRevision) {
        return submitRosterOperation(actor, player, name, state, operationId, expectedRevision, true);
    }

    private java.util.concurrent.CompletableFuture<Long> submitRosterOperation(UUID actor, UUID player, String name,
            JoinState state, UUID operationId, long expectedRevision, boolean requireCurrentRow) {
        if (!server.isSameThread()) throw new IllegalStateException("Roster mutations require the server thread");
        var operation = new RosterOperation(actor, operationId);
        String digest = rosterOperationDigest(actor, player, state, expectedRevision);
        var recorded = rosterOperations.get(operation);
        if (recorded != null) {
            if (!recorded.digest().equals(digest)) throw VeiledOperationException.translated("error.veiled.setup.conflict");
            return recorded.completion();
        }
        match.requireWaiting();
        if (requireCurrentRow && roster.find(player).isEmpty() && server.getPlayerList().getPlayer(player) == null) {
            throw new GameRuleException("UNKNOWN_PLAYER", java.util.List.of(player.toString()));
        }
        if (rosterOperations.size() >= RETAINED_ROSTER_OPERATIONS) {
            var expired = rosterOperations.entrySet().iterator();
            while (expired.hasNext()) {
                if (expired.next().getValue().completion().isDone()) {
                    expired.remove();
                    break;
                }
            }
            if (rosterOperations.size() >= RETAINED_ROSTER_OPERATIONS) {
                throw VeiledOperationException.translated("error.veiled.setup.saving");
            }
        }
        var completion = rosterPersistence.submit(player, name, state, operationId, digest, expectedRevision)
            .thenApply(ignored -> {
                long revision = preferenceRevision();
                if (revision != expectedRevision) {
                    try {
                        ensureParticipationEvidence();
                        roster.markRoleSetupDirty();
                    }
                    catch (RuntimeException failure) {
                        net.methanium.veiled.Veiled.LOGGER.warn("Could not refresh setup after a committed roster change", failure);
                    }
                }
                return revision;
            });
        rosterOperations.put(operation, new RecordedRosterOperation(digest, completion));
        return completion;
    }

    private static String rosterOperationDigest(UUID actor, UUID player, JoinState state, long revision) {
        try {
            var hash = java.security.MessageDigest.getInstance("SHA-256");
            String content = actor + "/" + player + "/" + state.name() + "/" + revision;
            return java.util.HexFormat.of().formatHex(hash.digest(content.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public java.util.concurrent.CompletableFuture<Long> explicitlyJoin(UUID playerId, String name) {
        return setWaitingJoinState(playerId, name, JoinState.EXPLICIT_YES);
    }

    public java.util.concurrent.CompletableFuture<Long> explicitlyLeave(UUID playerId, String name) {
        return setWaitingJoinState(playerId, name, JoinState.EXPLICIT_NO);
    }

    public java.util.concurrent.CompletableFuture<Long> resetJoinState(UUID playerId, String name) {
        return setWaitingJoinState(playerId, name, JoinState.UNDECIDED);
    }

    public boolean isKnownPlayer(UUID id) {
        return knownPlayers.name(id).isPresent() || roster.find(id).isPresent() || server.getPlayerList().getPlayer(id) != null;
    }

    public List<KnownPlayerDirectory.Identity> knownPlayerEntries() {
        return knownPlayers.entries();
    }

    public List<WaitingRoster.Entry> waitingRosterEntries() { return roster.entries(); }
    public JoinState participation(UUID player) { return roster.state(player); }

    public UUID resolveKnownPlayer(String value) {
        try { return UUID.fromString(value); } catch (IllegalArgumentException ignored) {}
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (player.getGameProfile().name().equalsIgnoreCase(value)) return player.getUUID();
        }
        return knownPlayers.find(value).or(() -> roster.findByName(value).map(WaitingRoster.Entry::playerId))
            .orElseThrow(() -> new GameRuleException("UNKNOWN_PLAYER", java.util.List.of(value)));
    }

    public String knownPlayerName(UUID playerId) {
        ServerPlayer online = server.getPlayerList().getPlayer(playerId);
        if (online != null) return online.getGameProfile().name();
        return knownPlayers.name(playerId).or(() -> roster.find(playerId).map(WaitingRoster.Entry::lastKnownName))
            .orElse(playerId.toString());
    }

    public List<WaitingPlayerStatus> waitingPlayerStatuses() {
        Map<UUID, String> online = onlinePlayerNames();
        java.util.LinkedHashSet<UUID> ids = new java.util.LinkedHashSet<>();
        roster.entries().stream().filter(entry -> entry.state() == JoinState.EXPLICIT_YES)
            .forEach(entry -> ids.add(entry.playerId()));
        ids.addAll(online.keySet());
        return ids.stream().map(id -> {
            boolean connected = online.containsKey(id);
            JoinState state = roster.state(id);
            String name = connected ? online.get(id) : knownPlayerName(id);
            return new WaitingPlayerStatus(id, name, state, connected, state.participates(connected) && match.eligibleForNextMatch(id));
        }).sorted(java.util.Comparator.comparing(WaitingPlayerStatus::name, String.CASE_INSENSITIVE_ORDER)
            .thenComparing(WaitingPlayerStatus::playerId)).toList();
    }

    Map<UUID, String> onlinePlayerNames() {
        Map<UUID, String> result = new java.util.LinkedHashMap<>();
        for (ServerPlayer player : server.getPlayerList().getPlayers())
            result.put(player.getUUID(), player.getGameProfile().name());
        return result;
    }

    public WaitingRoster.Snapshot waitingRosterSnapshot() {
        var requested = requestedRosterSnapshot();
        var participants = requested.participants().stream().filter(match::eligibleForNextMatch).toList();
        return new WaitingRoster.Snapshot(participants, participants.stream().filter(requested.connectedParticipants()::contains)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()), participants.stream().collect(java.util.stream.Collectors.toUnmodifiableMap(id -> id, this::knownPlayerName)));
    }

    public boolean veiledParticipant(ServerPlayer player) {
        GameSession active = match.session();
        return active != null ? active.findPlayer(player.getUUID()) != null : roster.participates(player.getUUID(), true);
    }

    public boolean inventoryRestricted(ServerPlayer player) { return veiledParticipant(player); }

    void enforceInventories() {
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            if (!placement.inventoryRestricted(player)) continue;
            GameSession session = match.session();
            var pending = match.pending();
            if (placement.privateWaitingRestricted(player) && (session == null || session.findPlayer(player.getUUID()) == null)
                    && (pending == null || !pending.participants().contains(player.getUUID()))) {
                InventoryPolicy.enforce(player); continue;
            }
            if (match.mutationsAllowed(session) && session.findPlayer(player.getUUID()) != null) {
                session.host().reconcileMatchInventory(session, player.getUUID());
                continue;
            }
            if (VeiledInventoryPolicy.enforceRestrictedStorage(player)) {
                net.methanium.veiled.Veiled.LOGGER.warn(
                    "Removed items from disabled inventory slots for {}",
                    player.getGameProfile().name()
                );
            }
        }
    }

    public boolean restrictedPlayer(ServerPlayer player) {
        if (placement.privateWaitingRestricted(player)) return true;
        if (player.isCreative() || player.isSpectator()) return false;
        return veiledParticipant(player);
    }

    public void queuePlayerInitialization(ServerPlayer player) {
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).transitioning(player);
        if (placement.installedSources()) placement.beginWaitingPlacement(player.getUUID());
        net.methanium.veiled.Veiled.LOGGER.debug(
            "[LOGIN] Queuing Veiled initialization player={} uuid={} tick={}",
            player.getGameProfile().name(), player.getUUID(), server.getTickCount());
        UUID playerId = player.getUUID();
        pendingConnections.put(playerId, new PendingConnection(player, server.getTickCount() + 1L, false));
    }

    public boolean replacePendingPlayer(ServerPlayer previous, ServerPlayer replacement) {
        var pending = pendingConnections.get(previous.getUUID());
        return pending != null && pending.player() == previous && pendingConnections.replace(previous.getUUID(), pending,
            new PendingConnection(replacement, pending.due(), pending.failureReported()));
    }

    void processPendingConnections(long tick) {
        rosterPersistence.tick(tick);
        knownPlayers.tick(tick);
        for (var entry : List.copyOf(pendingConnections.entrySet())) {
            UUID playerId = entry.getKey();
            var pending = entry.getValue();
            if (tick < pending.due() || pendingConnections.get(playerId) != pending) continue;
            ServerPlayer player = pending.player();
            if (server.getPlayerList().getPlayer(playerId) != player || player.isRemoved()) {
                pendingConnections.remove(playerId);
                continue;
            }
            try {
                initializeConnectedPlayer(player);
                if (pendingConnections.get(playerId) == pending) pendingConnections.remove(playerId);
            } catch (RuntimeException failure) {
                if (pendingConnections.get(playerId) == pending) {
                    pendingConnections.put(playerId, new PendingConnection(player, tick + 20, true));
                }
                if (!pending.failureReported()) {
                    net.methanium.veiled.Veiled.LOGGER.warn("Veiled join initialization will retry for {}", playerId, failure);
                    recoverFailedJoin(player, failure);
                }
            }
        }
    }

    void initializeConnectedPlayer(ServerPlayer player) {
        UUID playerId = player.getUUID();
        ensureParticipationEvidence();
        JoinState state = roster.state(playerId);
        boolean before = state.participates(false);
        try {
            knownPlayers.remember(playerId, player.getGameProfile().name());
        } catch (IllegalArgumentException invalid) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not retain advisory name for {}", playerId, invalid);
        }
        boolean after = state.participates(true);
        if (match.pending() == null && match.session() == null && before != after) roster.markRoleSetupDirty();
        MatchStartupCoordinator.PendingMatchStart pending = match.pending();
        if (pending != null && pending.session() != null) {
            GamePlayer pendingPlayer = pending.session().findPlayer(playerId);
            if (pendingPlayer != null) pendingPlayer.setConnected(true);
        }
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization BEGIN player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
        synchronizeHands(player);
        placement.publishRoom(player);
        presentation.synchronizeVoice(player);
        presentation.sendTabs(player);
        presentation.sendLifecycle(player);
        presentation.publishBookReference(player);
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.LobbyPresencePayload(waitingPlayerCount()));
        GameSession active = match.session();
        if (pending != null || !match.mutationsAllowed(active)) {
            placeConnectedWaiting(player);
            match.participantConnected(playerId);
            logPlayerInitialized(player);
            return;
        }
        GamePlayer gamePlayer = active.findPlayer(player.getUUID());
        if (gamePlayer == null) {
            placeConnectedWaiting(player);
            if (placement.installedSources()) placement.automaticObserverConnected(player);
            else player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("command.veiled.observe.available"));
            logPlayerInitialized(player);
            return;
        }
        gamePlayer.setConnected(true);
        try {
            placement.leaveScene(player);
            active.restoreMatchState(player.getUUID());
            match.reanchorPausedParticipant(player.getUUID());
            placement.activated(playerId, active.matchId().value());
        } catch (RuntimeException failure) {
            gamePlayer.setConnected(false);
            throw failure;
        }
        logPlayerInitialized(player);
    }

    private void placeConnectedWaiting(ServerPlayer player) {
        if (placement.installedSources()) prepareWaitingPlayer(player);
        else placement.requestLobby(player);
    }

    void logPlayerInitialized(ServerPlayer player) {
        presentation.connectedRecap(player);
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization END player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
    }

    void prepareWaitingPlayer(ServerPlayer player) {
        if (!placement.installedSources()) { placement.enterLobby(player); return; }
        placement.leaveScene(player);
        placement.beginWaitingPlacement(player.getUUID());
        player.stopRiding();
        player.setInvisible(false);
        player.setGlowingTag(false);
        player.setGameMode(GameType.ADVENTURE);
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        WorldLocation lobby = placement.waitingAnchor();
        MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        if (player.level() != lobby.level()) throw new IllegalStateException("Waiting placement failed");
        placement.waitingPlacementSucceeded(player.getUUID());
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(server).unmanaged(player);
    }

    void recoverFailedJoin(ServerPlayer player, RuntimeException originalFailure) {
        try {
            prepareWaitingPlayer(player);
        } catch (RuntimeException recoveryFailure) {
            originalFailure.addSuppressed(recoveryFailure);
            net.methanium.veiled.Veiled.LOGGER.error(
                "Could not recover {} to the permanent lobby after join failure",
                player.getGameProfile().name(), recoveryFailure);
            return;
        }
        GameSession active = match.session();
        if (active == null) return;
        GamePlayer participant = active.findPlayer(player.getUUID());
        if (participant == null) return;
        participant.setConnected(false);
        net.methanium.veiled.Veiled.LOGGER.error(
            "Participant {} is online but match-state restoration failed; they were recovered to the lobby",
            player.getGameProfile().name());
    }

    void onDisconnectEvent(ServerPlayer player) {
        UUID playerId = player.getUUID();
        var online = onlinePlayerNames();
        if (server.getPlayerList().getPlayer(playerId) == player) online.remove(playerId);
        refreshParticipationEvidence(online);
        departure.roomDisconnected(playerId);
        departure.setupDisconnected(playerId);
        match.participantDisconnected(playerId);
        pendingConnections.computeIfPresent(playerId, (id, pending) -> pending.player() == player ? null : pending);
        GameSession active = match.session();
        if (active != null) {
            GamePlayer gamePlayer = active.findPlayer(playerId);
            if (gamePlayer != null) {
                gamePlayer.setConnected(false);
                active.photography().cancelPlayerExposures(playerId);
            }
        }
        MatchStartupCoordinator.PendingMatchStart pending = match.pending();
        if (pending != null && pending.session() != null) {
            GamePlayer gamePlayer = pending.session().findPlayer(playerId);
            if (gamePlayer != null) gamePlayer.setConnected(false);
        }
        HandState previous = hands.get(playerId);
        hands.clear(playerId);
        if (previous != HandState.DOWN) pendingHandDownBroadcasts.add(playerId);
        departure.deferPreview(player);
        departure.deferEditor(playerId);
        if (active == null && match.pending() == null) {
            JoinState state = roster.state(playerId);
            if (state.participates(true) != state.participates(false)) roster.markRoleSetupDirty();
        }
    }

    void processPendingHandCleanup() {
        for (UUID playerId : List.copyOf(pendingHandDownBroadcasts)) {
            pendingHandDownBroadcasts.remove(playerId);
            try {
                broadcastHandState(playerId, HandState.DOWN);
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Could not publish hand-down state for disconnected player {}", playerId, failure);
            }
        }
    }
}

final class PlayerConnectionPorts {
    interface Match {
        GameSession session();
        GameSession requireSession();
        boolean healthy(GameSession session);
        boolean mutationsAllowed(GameSession session);
        MatchStartupCoordinator.PendingMatchStart pending();
        void requireWaiting();
        boolean eligibleForNextMatch(UUID player);
        void participantConnected(UUID player);
        void participantDisconnected(UUID player);
        void reanchorPausedParticipant(UUID player);
    }
    interface Roster {
        JoinState state(UUID player);
        boolean participates(UUID player, boolean online);
        List<WaitingRoster.Entry> entries();
        java.util.Optional<WaitingRoster.Entry> find(UUID player);
        java.util.Optional<WaitingRoster.Entry> findByName(String name);
        WaitingRoster.Snapshot snapshot(java.util.Map<UUID, String> online);
        void markRoleSetupDirty();
    }
    interface Presentation {
        void synchronizeVoice(ServerPlayer player);
        void sendLifecycle(ServerPlayer player);
        void publishBookReference(ServerPlayer player);
        boolean observing(UUID player);
        void resynchronizeObserver(ServerPlayer player);
        void sendTabs(ServerPlayer player);
        void connectedRecap(ServerPlayer player);
    }
    interface Placement {
        boolean installedSources();
        boolean privateWaitingRestricted(ServerPlayer player);
        boolean inventoryRestricted(ServerPlayer player);
        void beginWaitingPlacement(UUID player);
        void waitingPlacementSucceeded(UUID player);
        void publishRoom(ServerPlayer player);
        void activated(UUID player, UUID match);
        void requestLobby(ServerPlayer player);
        void enterLobby(ServerPlayer player);
        void leaveScene(ServerPlayer player);
        WorldLocation waitingAnchor();
        void automaticObserverConnected(ServerPlayer player);
    }
    interface Departure {
        void roomDisconnected(UUID player);
        void setupDisconnected(UUID player);
        void deferPreview(ServerPlayer player);
        void deferEditor(UUID player);
    }
    record Inputs(Match match, Roster roster, Presentation presentation, Placement placement, Departure departure) {
        Inputs {
            java.util.Objects.requireNonNull(match); java.util.Objects.requireNonNull(roster);
            java.util.Objects.requireNonNull(presentation); java.util.Objects.requireNonNull(placement);
            java.util.Objects.requireNonNull(departure);
        }
    }
    private PlayerConnectionPorts() {}

    static Inputs assemble(net.methanium.veiled.server.lifecycle.MatchRuntimeOwner.Access matchAccess,
            net.methanium.veiled.server.lifecycle.MatchRuntimeOwner matchRuntime,
            WaitingRoster roster,
            WaitingConfigurationCoordinator configuration, MatchStartupCoordinator startup,
            net.methanium.veiled.server.match.MatchAdministrationServices administration,
            net.methanium.veiled.infrastructure.voice.VoicePolicyService voice,
            net.methanium.veiled.server.presentation.MatchClientLifecyclePublisher lifecycle,
            net.methanium.veiled.server.audience.MatchAudienceService observers,
            net.methanium.veiled.server.observer.ObserverCoordinator observerLifecycle,
            PlayerTabPresentationService tabs, net.methanium.veiled.server.recap.ServerRecapDelivery recaps,
            WaitingRoomCoordinator room, net.methanium.veiled.server.runtime.PlayerWorldAccess worldAccess,
            net.methanium.veiled.server.spatial.PlayerSceneTransitionService scenes,
            java.util.function.Supplier<WorldLocation> waitingAnchor,
            PrivateMatchObserverPlacement<ServerPlayer> automaticObservers, MapPreviewCoordinator previews,
            net.methanium.veiled.map.runtime.MapEditorWorldController editor,
            SetupApplicationService setupApplications, boolean installedSources, Runnable requireWaiting,
            java.util.function.Predicate<UUID> eligibility) {
        return new Inputs(new Match() {
            public GameSession session() { return matchAccess.session(); }
            public GameSession requireSession() { return matchAccess.requireSession(); }
            public boolean healthy(GameSession session) { return matchAccess.healthy(session); }
            public boolean mutationsAllowed(GameSession session) { return matchAccess.healthy(session); }
            public MatchStartupCoordinator.PendingMatchStart pending() { return matchRuntime.pending(); }
            public void requireWaiting() { requireWaiting.run(); }
            public boolean eligibleForNextMatch(UUID player) { return eligibility.test(player); }
            public void participantConnected(UUID player) { startup.participantConnected(player); }
            public void participantDisconnected(UUID player) { startup.participantDisconnected(player); }
            public void reanchorPausedParticipant(UUID player) { administration.reanchorPausedParticipant(player); }
        }, new Roster() {
            public JoinState state(UUID player) { return roster.state(player); }
            public boolean participates(UUID player, boolean online) { return roster.participates(player, online); }
            public List<WaitingRoster.Entry> entries() { return roster.entries(); }
            public java.util.Optional<WaitingRoster.Entry> find(UUID player) { return roster.find(player); }
            public java.util.Optional<WaitingRoster.Entry> findByName(String name) { return roster.findByName(name); }
            public WaitingRoster.Snapshot snapshot(java.util.Map<UUID, String> online) { return roster.snapshot(online); }
            public void markRoleSetupDirty() { configuration.markRoleSetupDirty(); }
        }, new Presentation() {
            public void synchronizeVoice(ServerPlayer player) { voice.synchronize(player); }
            public void sendLifecycle(ServerPlayer player) { lifecycle.send(player); }
            public void publishBookReference(ServerPlayer player) { configuration.publishBookReference(player); }
            public boolean observing(UUID player) { return observers.observing(player); }
            public void resynchronizeObserver(ServerPlayer player) { observerLifecycle.resynchronize(player); }
            public void sendTabs(ServerPlayer player) { tabs.send(player); }
            public void connectedRecap(ServerPlayer player) { recaps.connected(player); }
        }, new Placement() {
            public boolean installedSources() { return installedSources; }
            public boolean privateWaitingRestricted(ServerPlayer player) { return installedSources && !room.active(player.getUUID()); }
            public boolean inventoryRestricted(ServerPlayer player) { return worldAccess.inventoryRestricted(player); }
            public void beginWaitingPlacement(UUID player) { room.beginWaitingPlacement(player); }
            public void waitingPlacementSucceeded(UUID player) { room.waitingPlacementSucceeded(player); }
            public void publishRoom(ServerPlayer player) { room.publish(player); }
            public void activated(UUID player, UUID match) { room.activated(player, match); }
            public void enterLobby(ServerPlayer player) { scenes.enterLobby(player); }
            public void requestLobby(ServerPlayer player) { scenes.requestLobby(player); }
            public void leaveScene(ServerPlayer player) { scenes.leave(player); }
            public WorldLocation waitingAnchor() { return waitingAnchor.get(); }
            public void automaticObserverConnected(ServerPlayer player) { automaticObservers.connected(player); }
        }, new Departure() {
            public void roomDisconnected(UUID player) { room.disconnected(player); }
            public void setupDisconnected(UUID player) { setupApplications.disconnected(player); configuration.disconnected(player); }
            public void deferPreview(ServerPlayer player) { previews.forget(player); }
            public void deferEditor(UUID player) { editor.deferDisconnected(player); }
        });
    }
}
