package net.methanium.veiled.server;

import net.methanium.veiled.game.session.error.GameRuleException;

import net.methanium.veiled.server.item.inventory.*;

import net.methanium.veiled.game.session.state.*;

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

import net.methanium.veiled.server.GameManager.WaitingPlayerStatus;

public final class PlayerConnectionCoordinator {
    private final GameManager manager;
    final Map<UUID, Long> pendingConnections = new HashMap<>();
    final Set<UUID> pendingHandDownBroadcasts = new HashSet<>();

    PlayerConnectionCoordinator(GameManager manager) { this.manager = manager; }

    public void toggleHand(UUID playerId, HandState gesture) {
        if (manager.session() != null) {
            manager.requireSession().requirePlayerInputs();
            if (!manager.healthyMatch(manager.session())) throw new GameRuleException("MATCH_FAULTED");
        }
        toggleHandState(playerId, gesture);
    }

    public int waitingPlayerCount() {
        return (int) waitingPlayerStatuses().stream().filter(status -> status.online() && status.included()).count();
    }

    public void resynchronize(UUID playerId) {
        ServerPlayer player = manager.server.getPlayerList().getPlayer(playerId);
        if (player != null) manager.voice.synchronize(player);
        if (player != null) manager.lifecycle().send(player);
        if (player != null) manager.configuration.publishBookReference(player);
        if (player != null && manager.observers().observing(playerId)) {
            manager.observerLifecycle().resynchronize(player);
            return;
        }
        if (manager.session() != null) {
            manager.session().views().resynchronize(playerId);
            if (manager.session().host() instanceof net.methanium.veiled.server.match.MinecraftMatchHost host)
                host.resynchronizeCartography(playerId);
        }
    }

    private void toggleHandState(UUID playerId, HandState gesture) {
        if (manager.session() != null) manager.session().requireParticipant(playerId);
        HandState state = manager.hands.toggle(playerId, gesture);
        broadcastHandState(playerId, state);
        if (manager.session() != null) manager.session().views().publishAll();
    }

    void broadcastHandState(UUID playerId, HandState state) {
        HandStatePayload payload = new HandStatePayload(playerId, state);
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) ServerPlayNetworking.send(player, payload);
    }

    void resetHands() {
        for (UUID playerId : manager.hands.clearAll().keySet()) broadcastHandState(playerId, HandState.DOWN);
    }

    void synchronizeHands(ServerPlayer target) {
        for (var entry : manager.hands.snapshot().entrySet()) {
            ServerPlayNetworking.send(target, new HandStatePayload(entry.getKey(), entry.getValue()));
        }
    }

    public List<UUID> lobbyPlayers() {
        return manager.session() == null ? waitingParticipants() : manager.session().players().stream().map(GamePlayer::id).toList();
    }

    public List<UUID> waitingParticipants() {
        return waitingRosterSnapshot().participants();
    }

    JoinState waitingJoinState(UUID playerId) { return manager.waitingRoster.state(playerId); }

    public void setWaitingJoinState(UUID playerId, String knownName, JoinState state) {
        manager.requireWaiting();
        boolean online = manager.server.getPlayerList().getPlayer(playerId) != null;
        boolean before = manager.waitingRoster.participates(playerId, online);
        boolean changed = manager.waitingRoster.setState(playerId, knownName, state);
        boolean after = manager.waitingRoster.participates(playerId, online);
        if (changed) manager.waitingRosterStore.save(manager.waitingRoster);
        if (changed || before != after) manager.configuration.markRoleSetupDirty();
    }

    public void explicitlyJoin(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.EXPLICIT_YES); }

    public void explicitlyLeave(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.EXPLICIT_NO); }

    public void resetJoinState(UUID playerId, String name) { setWaitingJoinState(playerId, name, JoinState.UNDECIDED); }

    public List<WaitingRoster.Entry> waitingRosterEntries() { return manager.waitingRoster.entries(); }

    public UUID resolveKnownPlayer(String value) {
        try { return UUID.fromString(value); } catch (IllegalArgumentException ignored) {}
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (player.getGameProfile().name().equalsIgnoreCase(value)) {
                if (manager.waitingRoster.remember(player.getUUID(), player.getGameProfile().name())) manager.waitingRosterStore.save(manager.waitingRoster);
                return player.getUUID();
            }
        }
        return manager.waitingRoster.findByName(value).map(WaitingRoster.Entry::playerId)
            .orElseThrow(() -> new GameRuleException("UNKNOWN_PLAYER", java.util.List.of(value)));
    }

    public String knownPlayerName(UUID playerId) {
        ServerPlayer online = manager.server.getPlayerList().getPlayer(playerId);
        if (online != null) return online.getGameProfile().name();
        return manager.waitingRoster.find(playerId).map(WaitingRoster.Entry::lastKnownName).orElse(playerId.toString());
    }

    public List<WaitingPlayerStatus> waitingPlayerStatuses() {
        Map<UUID, String> online = onlinePlayerNames();
        java.util.LinkedHashSet<UUID> ids = new java.util.LinkedHashSet<>();
        manager.waitingRoster.entries().forEach(entry -> ids.add(entry.playerId()));
        ids.addAll(online.keySet());
        return ids.stream().map(id -> {
            boolean connected = online.containsKey(id);
            JoinState state = manager.waitingRoster.state(id);
            String name = online.getOrDefault(id, manager.waitingRoster.find(id)
                .map(WaitingRoster.Entry::lastKnownName).orElse(id.toString()));
            return new WaitingPlayerStatus(id, name, state, connected, state.participates(connected) && manager.eligibleForNextMatch(id));
        }).sorted(java.util.Comparator.comparing(WaitingPlayerStatus::name, String.CASE_INSENSITIVE_ORDER)).toList();
    }

    Map<UUID, String> onlinePlayerNames() {
        Map<UUID, String> result = new java.util.LinkedHashMap<>();
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers())
            result.put(player.getUUID(), player.getGameProfile().name());
        return result;
    }

    public WaitingRoster.Snapshot waitingRosterSnapshot() {
        var requested = manager.waitingRoster.snapshot(onlinePlayerNames());
        var participants = requested.participants().stream().filter(manager::eligibleForNextMatch).toList();
        return new WaitingRoster.Snapshot(participants, requested.connectedParticipants().stream().filter(participants::contains)
            .collect(java.util.stream.Collectors.toUnmodifiableSet()), requested.names().entrySet().stream().filter(entry -> participants.contains(entry.getKey()))
            .collect(java.util.stream.Collectors.toUnmodifiableMap(Map.Entry::getKey, Map.Entry::getValue)));
    }

    public boolean veiledParticipant(ServerPlayer player) {
        GameSession active = manager.session();
        return active != null ? active.findPlayer(player.getUUID()) != null : manager.waitingRoster.participates(player.getUUID(), true);
    }

    public boolean inventoryRestricted(ServerPlayer player) { return veiledParticipant(player); }

    void enforceInventories() {
        for (ServerPlayer player : manager.server.getPlayerList().getPlayers()) {
            if (!manager.worldAccess().inventoryRestricted(player)) continue;
            GameSession session = manager.session();
            var pending = manager.matchRuntime.pending();
            if (manager.privateWaitingRestricted(player) && (session == null || session.findPlayer(player.getUUID()) == null)
                    && (pending == null || !pending.participants().contains(player.getUUID()))) {
                InventoryPolicy.enforce(player); continue;
            }
            if (manager.matchMutationsAllowed(session) && session.findPlayer(player.getUUID()) != null) {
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
        if (manager.privateWaitingRestricted(player)) return true;
        if (player.isCreative() || player.isSpectator()) return false;
        return veiledParticipant(player);
    }

    public void queuePlayerInitialization(ServerPlayer player) {
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(manager.server).transitioning(player);
        if (manager.installedSources()) manager.roomPresence.beginWaitingPlacement(player.getUUID());
        net.methanium.veiled.Veiled.LOGGER.debug(
            "[LOGIN] Queuing Veiled initialization player={} uuid={} tick={}",
            player.getGameProfile().name(), player.getUUID(), manager.server.getTickCount());
        UUID playerId = player.getUUID();
        pendingConnections.put(playerId, manager.server.getTickCount() + 1L);
    }

    void processPendingConnections(long tick) {
        for (var entry : List.copyOf(pendingConnections.entrySet())) {
            UUID playerId = entry.getKey();
            if (tick < entry.getValue()) continue;
            pendingConnections.remove(playerId);
            ServerPlayer player = manager.server.getPlayerList().getPlayer(playerId);
            if (player == null || player.isRemoved()) continue;
            try {
                initializeConnectedPlayer(player);
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Veiled post-join initialization failed for {} ({})",
                    player.getGameProfile().name(), player.getUUID(), failure);
                recoverFailedJoin(player, failure);
            }
        }
    }

    void initializeConnectedPlayer(ServerPlayer player) {
        UUID playerId = player.getUUID();
        JoinState state = manager.waitingRoster.state(playerId);
        boolean before = state.participates(false);
        boolean identityChanged = manager.waitingRoster.remember(playerId, player.getGameProfile().name());
        if (identityChanged) manager.waitingRosterStore.save(manager.waitingRoster);
        boolean after = state.participates(true);
        if (manager.matchRuntime.pending() == null && manager.session() == null && before != after) manager.configuration.markRoleSetupDirty();
        MatchStartupCoordinator.PendingMatchStart pending = manager.matchRuntime.pending();
        if (pending != null && pending.session() != null) {
            GamePlayer pendingPlayer = pending.session().findPlayer(playerId);
            if (pendingPlayer != null) pendingPlayer.setConnected(true);
        }
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization BEGIN player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
        synchronizeHands(player);
        manager.roomPresence.publish(player);
        manager.voice.synchronize(player);
        manager.tabs.send(player);
        manager.lifecycle().send(player);
        manager.recaps().connected(player);
        manager.configuration.publishBookReference(player);
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.match.LobbyPresencePayload(waitingPlayerCount()));
        GameSession active = manager.session();
        if (!manager.matchMutationsAllowed(active)) {
            prepareWaitingPlayer(player);
            manager.startup.participantConnected(playerId);
            logPlayerInitialized(player);
            return;
        }
        GamePlayer gamePlayer = active.findPlayer(player.getUUID());
        if (gamePlayer == null) {
            prepareWaitingPlayer(player);
            player.sendSystemMessage(net.minecraft.network.chat.Component.translatable("command.veiled.observe.available"));
            logPlayerInitialized(player);
            return;
        }
        gamePlayer.setConnected(true);
        try {
            active.restoreMatchState(player.getUUID());
            manager.matchAdministration().reanchorPausedParticipant(player.getUUID());
            manager.roomPresence.activated(playerId, active.matchId().value());
        } catch (RuntimeException failure) {
            gamePlayer.setConnected(false);
            throw failure;
        }
        logPlayerInitialized(player);
    }

    void logPlayerInitialized(ServerPlayer player) {
        net.methanium.veiled.Veiled.LOGGER.debug("[LOGIN] Veiled initialization END player={} level={}",
            player.getGameProfile().name(), player.level().dimension().identifier());
    }

    void prepareWaitingPlayer(ServerPlayer player) {
        if (!manager.installedSources()) { manager.scenes().enterLobby(player); return; }
        manager.scenes().leave(player);
        manager.roomPresence.beginWaitingPlacement(player.getUUID());
        player.stopRiding();
        player.setInvisible(false);
        player.setGlowingTag(false);
        player.setGameMode(GameType.ADVENTURE);
        InventoryPolicy.clear(player);
        PlayerSafetyPolicy.enforce(player);
        WorldLocation lobby = manager.worldHost.waitingAnchor();
        MinecraftPlayerAdapter.teleport(player, lobby.level(), lobby.position());
        player.setDeltaMovement(net.minecraft.world.phys.Vec3.ZERO);
        if (player.level() != lobby.level()) throw new IllegalStateException("Waiting placement failed");
        manager.roomPresence.waitingPlacementSucceeded(player.getUUID());
        net.methanium.veiled.server.spatial.VoiceRoutingRegistry.forServer(manager.server).unmanaged(player);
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
        GameSession active = manager.session();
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
        manager.roomPresence.disconnected(playerId);
        manager.setupDisconnected(playerId);
        manager.startup.participantDisconnected(playerId);
        pendingConnections.remove(playerId);
        GameSession active = manager.session();
        if (active != null) {
            GamePlayer gamePlayer = active.findPlayer(playerId);
            if (gamePlayer != null) {
                gamePlayer.setConnected(false);
                active.photography().cancelPlayerExposures(playerId);
            }
        }
        MatchStartupCoordinator.PendingMatchStart pending = manager.matchRuntime.pending();
        if (pending != null && pending.session() != null) {
            GamePlayer gamePlayer = pending.session().findPlayer(playerId);
            if (gamePlayer != null) gamePlayer.setConnected(false);
        }
        HandState previous = manager.hands.get(playerId);
        manager.hands.clear(playerId);
        if (previous != HandState.DOWN) pendingHandDownBroadcasts.add(playerId);
        manager.previews.deferDisconnectedPreview(playerId);
        manager.editorWorlds.deferDisconnected(playerId);
        if (active == null && manager.matchRuntime.pending() == null) {
            JoinState state = manager.waitingRoster.state(playerId);
            if (state.participates(true) != state.participates(false)) manager.configuration.markRoleSetupDirty();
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
