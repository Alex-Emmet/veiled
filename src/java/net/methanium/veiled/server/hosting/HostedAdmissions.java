package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.GuestAccess;
import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.HostingConfiguration.AdmissionLimits;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.admission.PeerStage;
import net.methanium.veiled.hosting.protocol.session.SessionKey;

import com.mojang.authlib.GameProfile;
import java.io.*;
import java.time.Duration;
import java.util.*;
import java.util.concurrent.CompletableFuture;
import net.fabricmc.fabric.api.networking.v1.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.mixin.hosting.HostingCommonConnectionAccess;
import net.methanium.veiled.network.payload.hosting.*;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.*;
import net.minecraft.server.players.PlayerList;

public final class HostedAdmissions {
    public record Pending(UUID id, UUID accountId, String name, boolean verified) {}
    public record LanAdmissionLoad(int occupiedActiveConnections, int activeExternalConnections, boolean locked) {}

    public static synchronized LanAdmissionLoad lanLoad(MinecraftServer server) {
        var connections = CONNECTIONS.get(server);
        var context = HostedServerContexts.get(server);
        return new LanAdmissionLoad(connections == null ? 0 : connections.admitted.size(),
            context == null ? 0 : context.admissionLimits().activeExternalConnections(), LOCKED.contains(server));
    }
    public enum Decision { REJECT, APPROVE_FOR_ROOM, APPROVE_AND_REMEMBER }
    public enum DecisionResult { REJECTED, APPROVED_FOR_ROOM, REMEMBERED, REMEMBER_FAILED, LOCKED, EXPIRED, FORBIDDEN, TRUST_LIMIT, CAPACITY }
    public enum AccessResult { APPLIED, NOT_SAVED, CONFLICT, FORBIDDEN }
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type("veiled:private_admission");
    private static final Map<MinecraftServer, Connections> CONNECTIONS = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<UUID>> APPROVED = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<UUID>> ROOM_APPROVALS = new IdentityHashMap<>();
    private static final long ADMISSION_TIMEOUT = Duration.ofSeconds(90).toNanos();
    private static long arrivalSequence;
    private static final Set<MinecraftServer> LOCKED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer,net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor> SAVES=new IdentityHashMap<>();
    private static final Map<MinecraftServer, CompletableFuture<Void>> STORAGE_DRAINS = new IdentityHashMap<>();
    private static final class TrustSaveState {
        CompletableFuture<Void> latest;
        boolean failed;
    }
    private static final Map<MinecraftServer,TrustSaveState> TRUST_SAVES=new IdentityHashMap<>();
    static final class PendingEntry {
        final UUID id = UUID.randomUUID();
        final long started = System.nanoTime();
        final long sequence = arrivalSequence++;
        final PeerBindingRegistry.Binding binding;
        final SessionKey challengeKey;
        GameProfile verified;
        ServerConfigurationPacketListenerImpl listener;
        boolean acknowledged, approved, offline;

        PendingEntry(PeerBindingRegistry.Binding binding, SessionKey challengeKey) {
            this.binding = binding;
            this.challengeKey = challengeKey;
        }
    }

    static final class AdmittedConnection {
        final UUID account;
        final PeerBindingRegistry.Binding binding;
        final long started;
        ServerConfigurationPacketListenerImpl waitingToFinish;
        boolean playing;

        AdmittedConnection(PendingEntry entry) {
            account = entry.verified.id();
            binding = entry.binding;
            started = entry.started;
            waitingToFinish = entry.listener;
        }
    }

    // All accesses occur under the HostedAdmissions monitor.
    static final class Connections {
        final IdentityHashMap<Connection, PendingEntry> pending = new IdentityHashMap<>();
        final IdentityHashMap<Connection, AdmittedConnection> admitted = new IdentityHashMap<>();
        private final Map<UUID, Connection> owners = new HashMap<>();
        private final AdmissionLimits limits;

        Connections(AdmissionLimits limits) {
            this.limits = limits;
        }

        boolean canReserve(Connection connection) {
            return pending.size() < limits.pendingAuthentications()
                && !pending.containsKey(connection) && !admitted.containsKey(connection);
        }

        boolean canAdmit(UUID account) {
            var owner = owners.get(account);
            return owner == null ? admitted.size() < limits.activeExternalConnections() : admitted.get(owner).playing;
        }

        boolean admit(Connection connection, PendingEntry entry) {
            if (pending.get(connection) != entry || !canAdmit(entry.verified.id())) return false;

            var next = new AdmittedConnection(entry);
            var previous = owners.put(next.account, connection);
            if (previous != null) admitted.remove(previous);
            pending.remove(connection);
            admitted.put(connection, next);
            return true;
        }

        PeerBindingRegistry.Binding remove(Connection connection) {
            var reservation = pending.remove(connection);
            if (reservation != null) return reservation.binding;

            var active = admitted.remove(connection);
            if (active == null) return null;
            owners.remove(active.account, connection);
            return active.binding;
        }

        Connection owner(UUID account) {
            return owners.get(account);
        }
    }
    private HostedAdmissions() {}

    public static void register() {
        PayloadTypeRegistry.clientboundConfiguration().register(HostingChallengePayload.TYPE, HostingChallengePayload.CODEC);
        PayloadTypeRegistry.clientboundConfiguration().register(HostingWaitingPayload.TYPE, HostingWaitingPayload.CODEC);
        PayloadTypeRegistry.serverboundConfiguration().register(HostingResponsePayload.TYPE, HostingResponsePayload.CODEC);
        ServerConfigurationConnectionEvents.BEFORE_CONFIGURE.register((listener, server) -> {
            var context = HostedServerContexts.get(server);
            var connection = ((HostingCommonConnectionAccess) listener).veiled$connection();
            if (context == null || connection.isMemoryConnection()) return;
            listener.addTask(new ConfigurationTask() {
                @Override public Type type() { return TASK; }
                @Override public void start(java.util.function.Consumer<Packet<?>> sender) {
                    server.execute(() -> configure(server, connection, listener));
                }
            });
        });
        ServerConfigurationNetworking.registerGlobalReceiver(HostingResponsePayload.TYPE, (payload, network) -> {
            byte[] owned = payload.data();
            network.server().execute(() -> acknowledge(network.server(), network.packetListener(), owned));
        });
        ServerConfigurationConnectionEvents.DISCONNECT.register((listener, server) ->
            disconnected(server, ((HostingCommonConnectionAccess) listener).veiled$connection()));
        ServerPlayConnectionEvents.JOIN.register((listener, sender, server) -> playing(server, ((HostingCommonConnectionAccess) listener).veiled$connection()));
        ServerPlayConnectionEvents.DISCONNECT.register((listener, server) -> disconnected(server, ((HostingCommonConnectionAccess) listener).veiled$connection()));
    }

    public static synchronized boolean beginLogin(MinecraftServer server, Connection connection) {
        var context = HostedServerContexts.get(server);
        if (context == null || connection.isMemoryConnection()) return true;
        if (LOCKED.contains(server)) return false;
        var connections = CONNECTIONS.computeIfAbsent(server, ignored -> new Connections(context.admissionLimits()));
        if (!connections.canReserve(connection)) return false;
        var binding = PeerBindingRegistry.consume(server, connection.getRemoteAddress());
        if (binding != null && (binding.revoked().get() || !RelayBindings.current(server, context, binding.epoch()))) return false;
        connections.pending.put(connection, new PendingEntry(binding, binding == null ? context.session() : binding.session()));
        return true;
    }

    public static synchronized void verified(MinecraftServer server, Connection connection, GameProfile profile) {
        var context = HostedServerContexts.get(server);
        PendingEntry entry = pendingEntry(server, connection);
        if (context != null && entry != null && !context.owner().equals(profile.id()) && connection.isConnected()) entry.verified = profile;
    }

    public static synchronized boolean isVerified(MinecraftServer server, Connection connection, GameProfile profile) {
        PendingEntry entry = pendingEntry(server, connection);
        return entry != null && profile.equals(entry.verified);
    }

    public static synchronized void identifyOffline(MinecraftServer server, Connection connection, GameProfile profile) {
        var context = HostedServerContexts.get(server);
        if (context == null || !context.access().get().settings().allowOfflineAccounts()
                || !profile.equals(net.minecraft.core.UUIDUtil.createOfflineProfile(profile.name()))) return;
        var owner = server.getSingleplayerProfile();
        if (owner != null && owner.name().equalsIgnoreCase(profile.name())) return;

        var entry = pendingEntry(server, connection);
        if (entry != null && entry.verified == null) entry.offline = true;
        verified(server, connection, profile);
    }

    public static synchronized boolean hasAdmissionCapacity(MinecraftServer server, Connection connection, GameProfile profile) {
        var connections = CONNECTIONS.get(server);
        var entry = connections == null ? null : connections.pending.get(connection);
        return entry != null && profile.equals(entry.verified) && current(server, entry) && connections.canAdmit(profile.id());
    }

    public static synchronized boolean replacingPlayer(MinecraftServer server, Connection connection) {
        var entry = pendingEntry(server, connection);
        if (entry == null || entry.verified == null || !hasAdmissionCapacity(server, connection, entry.verified)) return false;

        var player = server.getPlayerList().getPlayer(entry.verified.id());
        return player != null
            && ((HostingCommonConnectionAccess) player.connection).veiled$connection() == CONNECTIONS.get(server).owner(entry.verified.id());
    }

    private static synchronized void configure(MinecraftServer server, Connection connection, ServerConfigurationPacketListenerImpl listener) {
        PendingEntry entry = pendingEntry(server, connection);
        var context = HostedServerContexts.get(server);
        if (context == null || entry == null || !current(server, entry) || entry.verified == null || !connection.isConnected()
                || !ServerConfigurationNetworking.canSend(listener, HostingChallengePayload.TYPE)) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            return;
        }
        entry.listener = listener;
        if (!CONNECTIONS.get(server).canAdmit(entry.verified.id())) {
            rejectCapacity(server, connection, entry);
            return;
        }
        if (!applyPolicy(server, context, entry)) {
            listener.disconnect(Component.translatable("hosting.veiled.not_approved"));
            return;
        }
        try {
            byte[] challenge = HostingProtocol.encode(out -> {
                HostingProtocol.session(out, entry.challengeKey);
                HostingProtocol.uuid(out, entry.id);
                HostingProtocol.compatibility(out, HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()));
            });
            ServerConfigurationNetworking.send(listener, new HostingChallengePayload(challenge));
        } catch (IOException failure) { listener.disconnect(Component.translatable("hosting.veiled.admission_failed")); }
    }

    /** Returns false when the current policy turns this account away. */
    private static boolean applyPolicy(MinecraftServer server, HostedServerContext context, PendingEntry entry) {
        var policy = context.access().get().settings().admission();
        entry.approved = policy == AdmissionPolicy.CODE_ONLY
            // An unverified ID is only a name, so it never counts as remembered.
            || !entry.offline && APPROVED.computeIfAbsent(server, ignored -> new HashSet<>(context.approvedPlayers())).contains(entry.verified.id())
            || ROOM_APPROVALS.getOrDefault(server, Set.of()).contains(entry.verified.id());
        return entry.approved || policy != AdmissionPolicy.APPROVED_PLAYERS;
    }

    private static synchronized void acknowledge(MinecraftServer server, ServerConfigurationPacketListenerImpl listener, byte[] response) {
        Connection connection = ((HostingCommonConnectionAccess) listener).veiled$connection();
        PendingEntry entry = pendingEntry(server, connection);
        var context = HostedServerContexts.get(server);
        if (entry == null || context == null || entry.listener != listener) return;
        try (var in = new DataInputStream(new ByteArrayInputStream(response))) {
            if (!current(server, entry) || !HostingProtocol.session(in).equals(entry.challengeKey)
                    || !HostingProtocol.uuid(in).equals(entry.id)
                    || !HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()).accepts(HostingProtocol.compatibility(in),
                        entry.binding == null ? JoinRoute.DIRECT_LAN : JoinRoute.RELAY)) throw new IOException("Incompatible session");
            HostingProtocol.end(in);
            entry.acknowledged = true;
            if (!complete(server, entry, connection) && pendingEntry(server, connection) == entry
                    && ServerConfigurationNetworking.canSend(listener, HostingWaitingPayload.TYPE))
                ServerConfigurationNetworking.send(listener, HostingWaitingPayload.INSTANCE);
        } catch (IOException | IllegalArgumentException invalid) { listener.disconnect(Component.translatable("hosting.veiled.incompatible")); }
    }

    public static synchronized List<Pending> pending(MinecraftServer server) {
        var connections = CONNECTIONS.get(server);
        return connections == null ? List.of() : connections.pending.values().stream().filter(entry -> entry.listener != null && entry.acknowledged && !entry.approved && entry.verified != null)
            .sorted(Comparator.comparingLong(entry -> entry.sequence))
            .map(entry -> new Pending(entry.id, entry.verified.id(), entry.verified.name(), !entry.offline)).toList();
    }

    public static CompletableFuture<DecisionResult> decide(MinecraftServer server, UUID admission, Decision decision) {
        var result = new CompletableFuture<DecisionResult>();
        server.execute(() -> {
            synchronized (HostedAdmissions.class) {
                var context = HostedServerContexts.get(server);
                if (context == null) { result.complete(DecisionResult.EXPIRED); return; }
                if (!localOwner(server, context)) {
                    result.complete(DecisionResult.FORBIDDEN); return;
                }
                var connections = CONNECTIONS.get(server);
                if (connections == null) { result.complete(DecisionResult.EXPIRED); return; }
                for (var item : connections.pending.entrySet()) {
                    PendingEntry entry = item.getValue();
                    Connection connection = item.getKey();
                    if (!entry.id.equals(admission) || entry.listener == null || entry.verified == null
                            || !entry.acknowledged || entry.approved || !connection.isConnected()) continue;
                    if (System.nanoTime() - entry.started >= ADMISSION_TIMEOUT || !current(server, entry)) {
                        result.complete(DecisionResult.EXPIRED); return;
                    }
                    if (decision == Decision.REJECT) {
                        turnAway(server, connection, connections.remove(connection), "hosting.veiled.rejected");
                        result.complete(DecisionResult.REJECTED);
                    }
                    else {
                        if (LOCKED.contains(server)) { result.complete(DecisionResult.LOCKED); return; }
                        var accounts=APPROVED.computeIfAbsent(server,ignored -> new HashSet<>(context.approvedPlayers()));
                        boolean remember = decision == Decision.APPROVE_AND_REMEMBER && !entry.offline;
                        if (remember && !accounts.contains(entry.verified.id()) && accounts.size()>=1024) {
                            result.complete(DecisionResult.TRUST_LIMIT); return;
                        }
                        entry.approved = true;
                        if (!complete(server, entry, connection)) {
                            entry.approved = false;
                            result.complete(DecisionResult.CAPACITY); return;
                        }
                        ROOM_APPROVALS.computeIfAbsent(server, ignored -> new HashSet<>()).add(entry.verified.id());
                        if (!remember) result.complete(DecisionResult.APPROVED_FOR_ROOM);
                        else {
                            accounts.add(entry.verified.id());
                            persistRemembered(server,context,Set.copyOf(accounts),result);
                        }
                    }
                    return;
                }
                result.complete(DecisionResult.EXPIRED);
            }
        });
        return result;
    }

    /** Changes who may join a running room. The expected revision rejects a change based on an outdated view. */
    public static CompletableFuture<AccessResult> changeAccess(MinecraftServer server, long expectedRevision,
            GuestAccess settings, boolean locked) {
        var result = new CompletableFuture<AccessResult>();
        server.execute(() -> {
            synchronized (HostedAdmissions.class) {
                var context = HostedServerContexts.get(server);
                if (context == null || STORAGE_DRAINS.containsKey(server) || !localOwner(server, context)) {
                    result.complete(AccessResult.FORBIDDEN);
                    return;
                }
                var previous = context.access().get();
                if (previous.revision() != expectedRevision) {
                    result.complete(AccessResult.CONFLICT);
                    return;
                }

                boolean saved = previous.saved() && settings.equals(previous.settings());
                var changed = new HostedAccess(Math.incrementExact(previous.revision()), settings, saved);
                context.access().set(changed);
                // Close the door first, so a looser policy cannot admit someone who is still waiting.
                if (locked != LOCKED.contains(server)) locked(server, locked);
                reconsiderPending(server, context);
                if (saved) {
                    result.complete(AccessResult.APPLIED);
                    return;
                }

                saves(server).run(() -> GuestAccessStore.save(context.storage().profileRoot(), settings)).whenComplete((ignored, failure) -> {
                    if (failure != null) net.methanium.veiled.Veiled.LOGGER.error("Could not save guest access", failure);
                    else context.access().compareAndSet(changed, new HostedAccess(changed.revision(), settings, true));
                    result.complete(failure == null ? AccessResult.APPLIED : AccessResult.NOT_SAVED);
                });
            }
        });
        return result;
    }

    private static void reconsiderPending(MinecraftServer server, HostedServerContext context) {
        var connections = CONNECTIONS.get(server);
        if (connections == null) return;
        for (var connection : List.copyOf(connections.pending.keySet())) {
            var entry = connections.pending.get(connection);
            if (entry == null || entry.listener == null) continue;

            boolean allowed = applyPolicy(server, context, entry);
            if (!allowed || !current(server, entry)) {
                turnAway(server, connection, connections.remove(connection), allowed
                    ? "hosting.veiled.authentication_failed" : "hosting.veiled.not_approved");
            } else complete(server, entry, connection);
        }
    }

    public static CompletableFuture<DecisionResult> retryRemembering(MinecraftServer server) {
        var result=new CompletableFuture<DecisionResult>();
        server.execute(() -> {
            synchronized (HostedAdmissions.class) {
                var context=HostedServerContexts.get(server);
                if (storageStopping(server, result)) return;
                if (context == null || !localOwner(server, context)) {
                    result.complete(DecisionResult.FORBIDDEN); return;
                }
                persistRemembered(server,context,Set.copyOf(APPROVED.getOrDefault(server,context.approvedPlayers())),result);
            }
        });
        return result;
    }

    private static void persistRemembered(MinecraftServer server,HostedServerContext context,Set<UUID> accounts,
            CompletableFuture<DecisionResult> result) {
        if (storageStopping(server, result)) return;

        var state=TRUST_SAVES.computeIfAbsent(server,ignored -> new TrustSaveState());
        var saving=saves(server).run(() -> ApprovedPlayersStore.save(context.storage().profileRoot(),accounts));
        state.latest=saving; state.failed=false;
        saving.whenComplete((ignored,failure) -> {
            if (failure!=null) net.methanium.veiled.Veiled.LOGGER.error("Could not persist approved private-session accounts",failure);
            synchronized (HostedAdmissions.class) { if (state.latest==saving) state.failed=failure!=null; }
            result.complete(failure==null?DecisionResult.REMEMBERED:DecisionResult.REMEMBER_FAILED);
        });
    }

    private static net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor saves(MinecraftServer server) {
        return SAVES.computeIfAbsent(server, ignored ->
            new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor("Veiled-Approved-Players", 32));
    }

    private static boolean storageStopping(MinecraftServer server, CompletableFuture<DecisionResult> result) {
        if (!STORAGE_DRAINS.containsKey(server)) return false;
        result.complete(DecisionResult.LOCKED);
        return true;
    }

    private static boolean localOwner(MinecraftServer server, HostedServerContext context) {
        var owner = server.getPlayerList().getPlayer(context.owner());
        return owner != null && ((HostingCommonConnectionAccess) owner.connection).veiled$connection().isMemoryConnection();
    }
    public static synchronized boolean rememberingFailed(MinecraftServer server) {
        var state=TRUST_SAVES.get(server);
        return state!=null && state.failed;
    }

    private static boolean complete(MinecraftServer server, PendingEntry entry, Connection connection) {
        if (LOCKED.contains(server) || !entry.approved || !entry.acknowledged || !connection.isConnected()
                || !current(server, entry)) return false;

        var connections = CONNECTIONS.get(server);
        var previous = connections.owner(entry.verified.id());
        var replaced = connections.admitted.get(previous);
        if (!connections.admit(connection, entry)) {
            rejectCapacity(server, connection, entry);
            return false;
        }
        if (replaced != null) {
            var player = server.getPlayerList().getPlayer(replaced.account);
            if (player != null && ((HostingCommonConnectionAccess) player.connection).veiled$connection() == previous) {
                player.connection.disconnect(PlayerList.DUPLICATE_LOGIN_DISCONNECT_MESSAGE);
            } else previous.disconnect(PlayerList.DUPLICATE_LOGIN_DISCONNECT_MESSAGE);
            closeBinding(replaced.binding);
        }
        finishConfiguration(server, connection);
        return CONNECTIONS.get(server) == connections && connections.admitted.containsKey(connection);
    }

    private static void rejectCapacity(MinecraftServer server, Connection connection, PendingEntry entry) {
        var reason = CONNECTIONS.get(server).owner(entry.verified.id()) == null
            ? Component.translatable("multiplayer.disconnect.server_full") : PlayerList.DUPLICATE_LOGIN_DISCONNECT_MESSAGE;
        entry.listener.disconnect(reason);
        disconnected(server, connection);
    }

    private static void finishConfiguration(MinecraftServer server, Connection connection) {
        var connections = CONNECTIONS.get(server);
        var admitted = connections == null ? null : connections.admitted.get(connection);
        // Vanilla rejects a configuration finish while the previous player is still in the world.
        if (admitted == null || admitted.waitingToFinish == null || !connection.isConnected()
                || server.getPlayerList().getPlayer(admitted.account) != null) return;

        var listener = admitted.waitingToFinish;
        var context = HostedServerContexts.get(server);
        if (context == null || admitted.binding != null && !currentRelay(server, context, admitted.binding)) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            disconnected(server, connection);
            return;
        }

        admitted.waitingToFinish = null;
        try {
            listener.completeTask(TASK);
        } catch (RuntimeException failure) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            disconnected(server, connection);
            throw failure;
        }
    }

    private static synchronized void playing(MinecraftServer server, Connection connection) {
        var connections = CONNECTIONS.get(server);
        var admitted = connections == null ? null : connections.admitted.get(connection);
        if (admitted == null || admitted.playing) return;

        var context = HostedServerContexts.get(server);
        if (context == null || admitted.binding != null && !currentRelay(server, context, admitted.binding)) return;

        admitted.playing = true;
        if (admitted.binding != null) admitted.binding.changed().accept(PeerStage.PLAYING);
    }

    private static boolean current(MinecraftServer server, PendingEntry entry) {
        var context = HostedServerContexts.get(server);
        return context != null && (!entry.offline || context.access().get().settings().allowOfflineAccounts())
            && (entry.binding == null ? entry.challengeKey.equals(context.session())
            : currentRelay(server, context, entry.binding));
    }

    private static boolean currentRelay(MinecraftServer server, HostedServerContext context, PeerBindingRegistry.Binding binding) {
        return !binding.revoked().get() && RelayBindings.current(server, context, binding.epoch());
    }

    private static void closeBinding(PeerBindingRegistry.Binding binding) {
        if (binding != null) binding.changed().accept(PeerStage.CLOSED);
    }

    public static void revokeRelay(MinecraftServer server, RelayEpoch epoch) {
        List<Map.Entry<Connection, PeerBindingRegistry.Binding>> revoked = new ArrayList<>();
        synchronized (HostedAdmissions.class) {
            var connections = CONNECTIONS.get(server);
            if (connections == null) return;
            connections.pending.forEach((connection, entry) -> collectRevoked(epoch, connection, entry.binding, revoked));
            connections.admitted.forEach((connection, active) -> collectRevoked(epoch, connection, active.binding, revoked));
            for (var item : revoked) connections.remove(item.getKey());
        }
        for (var item : revoked) turnAway(server, item.getKey(), item.getValue(), "hosting.veiled.online_stopped");
    }

    /** Ignores the guest at once, but closes only after the reason has travelled through the relay. */
    private static void turnAway(MinecraftServer server, Connection connection, PeerBindingRegistry.Binding binding, String key) {
        var reason = Component.translatable(key);
        if (!(connection.getPacketListener() instanceof net.minecraft.server.network.ServerCommonPacketListenerImpl)) {
            connection.disconnect(reason);
            closeBinding(binding);
            return;
        }
        connection.send(new net.minecraft.network.protocol.common.ClientboundDisconnectPacket(reason));
        connection.setReadOnly();
        CompletableFuture.delayedExecutor(500, java.util.concurrent.TimeUnit.MILLISECONDS, server).execute(() -> {
            connection.disconnect(reason);
            closeBinding(binding);
        });
    }

    private static void collectRevoked(RelayEpoch epoch, Connection connection, PeerBindingRegistry.Binding binding,
            List<Map.Entry<Connection, PeerBindingRegistry.Binding>> revoked) {
        if (binding != null && binding.epoch().equals(epoch)) revoked.add(Map.entry(connection, binding));
    }

    public static synchronized void disconnected(MinecraftServer server, Connection connection) {
        var connections = CONNECTIONS.get(server);
        if (connections != null) closeBinding(connections.remove(connection));
    }

    public static synchronized void tick(MinecraftServer server) {
        var connections = CONNECTIONS.get(server);
        if (connections == null) return;
        long now = System.nanoTime();
        for (var connection : List.copyOf(connections.pending.keySet())) {
            var entry = connections.pending.get(connection);
            if (entry != null && (!connection.isConnected() || now - entry.started >= ADMISSION_TIMEOUT)) {
                connection.disconnect(Component.translatable("hosting.veiled.admission_timeout"));
                disconnected(server, connection);
            }
        }
        for (var connection : List.copyOf(connections.admitted.keySet())) {
            var active = connections.admitted.get(connection);
            if (active == null) continue;
            if (!connection.isConnected() || active.waitingToFinish != null && now - active.started >= ADMISSION_TIMEOUT) {
                connection.disconnect(Component.translatable("hosting.veiled.admission_timeout"));
                disconnected(server, connection);
            } else if (active.waitingToFinish != null) finishConfiguration(server, connection);
        }
    }
    public static synchronized void locked(MinecraftServer server, boolean locked) {
        if (locked || STORAGE_DRAINS.containsKey(server)) LOCKED.add(server);
        else {
            LOCKED.remove(server);
            server.execute(() -> {
                synchronized (HostedAdmissions.class) {
                    if (LOCKED.contains(server)) return;
                    var connections = CONNECTIONS.get(server);
                    if (connections != null) for (var connection : List.copyOf(connections.pending.keySet())) {
                        var entry = connections.pending.get(connection);
                        if (entry != null) complete(server, entry, connection);
                    }
                }
            });
        }
    }
    public static synchronized boolean locked(MinecraftServer server) { return LOCKED.contains(server); }
    public static synchronized void stop(MinecraftServer server) {
        if (STORAGE_DRAINS.containsKey(server)) return;
        LOCKED.add(server);
        var saves = SAVES.get(server);
        STORAGE_DRAINS.put(server, saves == null ? CompletableFuture.completedFuture(null) : saves.drain());

        var connections = CONNECTIONS.remove(server);
        APPROVED.remove(server);
        ROOM_APPROVALS.remove(server);
        TRUST_SAVES.remove(server);
        PeerBindingRegistry.clear(server);
        if (connections != null) {
            connections.pending.forEach((connection, entry) -> stopConnection(connection, entry.binding));
            connections.admitted.forEach((connection, active) -> stopConnection(connection, active.binding));
        }
    }

    private static void stopConnection(Connection connection, PeerBindingRegistry.Binding binding) {
        try {
            connection.disconnect(Component.translatable("hosting.veiled.stopped"));
            closeBinding(binding);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.warn("Could not close a hosted connection during shutdown", failure);
        }
    }

    public static synchronized CompletableFuture<Void> beginStorageShutdown(MinecraftServer server) {
        stop(server);
        return STORAGE_DRAINS.get(server).copy();
    }

    public static CompletableFuture<Void> releaseAfter(MinecraftServer server, HostedServerContext context,
            CompletableFuture<Void> storage) {
        var drained = beginStorageShutdown(server);
        RelayBindings.release(server);
        return HostedServerContexts.releaseAfter(server, context, CompletableFuture.allOf(storage, drained));
    }

    public static synchronized boolean finishRelease(MinecraftServer server, HostedServerContext context) {
        var drained = STORAGE_DRAINS.get(server);
        if (drained == null || !drained.isDone() || drained.isCompletedExceptionally()
                || !HostedServerContexts.forgetReleased(server, context)) return false;

        SAVES.remove(server);
        STORAGE_DRAINS.remove(server);
        LOCKED.remove(server);
        return true;
    }

    private static PendingEntry pendingEntry(MinecraftServer server, Connection connection) {
        var connections = CONNECTIONS.get(server);
        return connections == null ? null : connections.pending.get(connection);
    }
}
