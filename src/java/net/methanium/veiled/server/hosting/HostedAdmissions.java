package net.methanium.veiled.server.hosting;

import net.methanium.veiled.hosting.protocol.HostingProtocol;
import net.methanium.veiled.hosting.protocol.admission.AdmissionPolicy;
import net.methanium.veiled.hosting.protocol.admission.JoinRoute;
import net.methanium.veiled.hosting.protocol.admission.PeerStage;
import net.methanium.veiled.hosting.protocol.session.SessionKey;
import net.methanium.veiled.hosting.protocol.session.SharingMode;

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

public final class HostedAdmissions {
    public record Pending(UUID id, UUID accountId, String name) {}
    public record LanAdmissionLoad(int occupiedExternalEntries, int externalEntryLimit, boolean locked) {}
    private static final int EXTERNAL_ENTRY_LIMIT = 32;

    public static synchronized LanAdmissionLoad lanLoad(MinecraftServer server) {
        var entries = ENTRIES.get(server);
        return new LanAdmissionLoad(entries == null ? 0 : entries.size(), EXTERNAL_ENTRY_LIMIT, LOCKED.contains(server));
    }
    public enum Decision { REJECT, APPROVE_FOR_ROOM, APPROVE_AND_REMEMBER }
    public enum DecisionResult { REJECTED, APPROVED_FOR_ROOM, REMEMBERED, REMEMBER_FAILED, LOCKED, EXPIRED, FORBIDDEN, TRUST_LIMIT }
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type("veiled:private_admission");
    private static final Map<MinecraftServer, IdentityHashMap<Connection, Entry>> ENTRIES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<UUID>> APPROVED = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<UUID>> ADMITTED = new IdentityHashMap<>();
    private static long arrivalSequence;
    private static final Set<MinecraftServer> LOCKED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer,net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor> SAVES=new IdentityHashMap<>();
    private static final Map<MinecraftServer, CompletableFuture<Void>> STORAGE_DRAINS = new IdentityHashMap<>();
    private static final class TrustSaveState {
        CompletableFuture<Void> latest;
        boolean failed;
    }
    private static final Map<MinecraftServer,TrustSaveState> TRUST_SAVES=new IdentityHashMap<>();
    private static final class Entry {
        final UUID id = UUID.randomUUID();
        final long started = System.nanoTime();
        final long sequence = arrivalSequence++;
        final PeerBindingRegistry.Binding binding;
        final SessionKey challengeKey;
        GameProfile verified;
        ServerConfigurationPacketListenerImpl listener;
        boolean acknowledged, approved, completed;
        Entry(PeerBindingRegistry.Binding binding, SessionKey challengeKey) { this.binding = binding; this.challengeKey = challengeKey; }
    }
    private HostedAdmissions() {}

    public static void register() {
        PayloadTypeRegistry.clientboundConfiguration().register(HostingChallengePayload.TYPE, HostingChallengePayload.CODEC);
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
        var entries = ENTRIES.computeIfAbsent(server, ignored -> new IdentityHashMap<>());
        if (entries.containsKey(connection) || entries.size() >= EXTERNAL_ENTRY_LIMIT || LOCKED.contains(server)) return false;
        var binding = PeerBindingRegistry.consume(server, connection.getRemoteAddress());
        if (context.sharingMode() == SharingMode.INTERNET_ONLY && binding == null) return false;
        if (binding != null && (binding.revoked().get() || !RelayBindings.current(server, context, binding.epoch()))) return false;
        entries.put(connection, new Entry(binding, binding == null ? context.session() : binding.session()));
        return true;
    }

    public static synchronized void verified(MinecraftServer server, Connection connection, GameProfile profile) {
        var context = HostedServerContexts.get(server);
        Entry entry = entry(server, connection);
        if (context != null && entry != null && !context.owner().equals(profile.id()) && connection.isConnected()) entry.verified = profile;
    }

    public static synchronized boolean isVerified(MinecraftServer server, Connection connection, GameProfile profile) {
        Entry entry = entry(server, connection);
        return entry != null && profile.equals(entry.verified);
    }

    public static synchronized void identifyOffline(MinecraftServer server, Connection connection, GameProfile profile) {
        var context = HostedServerContexts.get(server);
        if (context == null || !context.launch().allowOfflineAccounts()
                || !profile.equals(net.minecraft.core.UUIDUtil.createOfflineProfile(profile.name()))) return;
        var owner = server.getSingleplayerProfile();
        if (owner != null && owner.name().equalsIgnoreCase(profile.name())) return;
        verified(server, connection, profile);
    }

    private static synchronized void configure(MinecraftServer server, Connection connection, ServerConfigurationPacketListenerImpl listener) {
        Entry entry = entry(server, connection);
        var context = HostedServerContexts.get(server);
        if (context == null || entry == null || !current(server, entry) || entry.verified == null || !connection.isConnected()
                || !ServerConfigurationNetworking.canSend(listener, HostingChallengePayload.TYPE)) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            return;
        }
        entry.listener = listener;
        var approved = APPROVED.computeIfAbsent(server, ignored -> new HashSet<>(context.approvedPlayers()));
        entry.approved = context.admissionPolicy() == AdmissionPolicy.CODE_ONLY || approved.contains(entry.verified.id())
            || ADMITTED.getOrDefault(server, Set.of()).contains(entry.verified.id());
        if (context.admissionPolicy() == AdmissionPolicy.APPROVED_PLAYERS && !entry.approved) {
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

    private static synchronized void acknowledge(MinecraftServer server, ServerConfigurationPacketListenerImpl listener, byte[] response) {
        Connection connection = ((HostingCommonConnectionAccess) listener).veiled$connection();
        Entry entry = entry(server, connection);
        var context = HostedServerContexts.get(server);
        if (entry == null || context == null || entry.listener != listener || entry.completed) return;
        try (var in = new DataInputStream(new ByteArrayInputStream(response))) {
            if (!current(server, entry) || !HostingProtocol.session(in).equals(entry.challengeKey)
                    || !HostingProtocol.uuid(in).equals(entry.id)
                    || !HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()).accepts(HostingProtocol.compatibility(in),
                        entry.binding == null ? JoinRoute.DIRECT_LAN : JoinRoute.RELAY)) throw new IOException("Incompatible session");
            HostingProtocol.end(in);
            entry.acknowledged = true;
            if (!LOCKED.contains(server)) complete(server, entry, connection);
        } catch (IOException | IllegalArgumentException invalid) { listener.disconnect(Component.translatable("hosting.veiled.incompatible")); }
    }

    public static synchronized List<Pending> pending(MinecraftServer server) {
        var entries = ENTRIES.get(server);
        return entries == null ? List.of() : entries.values().stream().filter(entry -> entry.listener != null && entry.acknowledged && !entry.approved && entry.verified != null)
            .sorted(Comparator.comparingLong(entry -> entry.sequence))
            .map(entry -> new Pending(entry.id, entry.verified.id(), entry.verified.name())).toList();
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
                var entries = ENTRIES.get(server);
                if (entries == null) { result.complete(DecisionResult.EXPIRED); return; }
                for (var item : entries.entrySet()) {
                    Entry entry = item.getValue();
                    if (!entry.id.equals(admission) || entry.listener == null || entry.verified == null
                            || !entry.acknowledged || entry.approved || entry.completed || !item.getKey().isConnected()) continue;
                    if (System.nanoTime() - entry.started >= Duration.ofSeconds(90).toNanos()) {
                        result.complete(DecisionResult.EXPIRED); return;
                    }
                    if (decision == Decision.REJECT) {
                        entry.listener.disconnect(Component.translatable("hosting.veiled.rejected"));
                        disconnected(server, item.getKey());
                        result.complete(DecisionResult.REJECTED);
                    }
                    else {
                        if (LOCKED.contains(server)) { result.complete(DecisionResult.LOCKED); return; }
                        var accounts=APPROVED.computeIfAbsent(server,ignored -> new HashSet<>(context.approvedPlayers()));
                        if (decision == Decision.APPROVE_AND_REMEMBER && !accounts.contains(entry.verified.id()) && accounts.size()>=1024) {
                            result.complete(DecisionResult.TRUST_LIMIT); return;
                        }
                        entry.approved = true;
                        ADMITTED.computeIfAbsent(server, ignored -> new HashSet<>()).add(entry.verified.id());
                        complete(server, entry, item.getKey());
                        if (decision == Decision.APPROVE_FOR_ROOM) result.complete(DecisionResult.APPROVED_FOR_ROOM);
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
        var saving=SAVES.computeIfAbsent(server,ignored -> new net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor("Veiled-Approved-Players",32))
            .run(() -> ApprovedPlayersStore.save(context.storage().profileRoot(),accounts));
        state.latest=saving; state.failed=false;
        saving.whenComplete((ignored,failure) -> {
            if (failure!=null) net.methanium.veiled.Veiled.LOGGER.error("Could not persist approved private-session accounts",failure);
            synchronized (HostedAdmissions.class) { if (state.latest==saving) state.failed=failure!=null; }
            result.complete(failure==null?DecisionResult.REMEMBERED:DecisionResult.REMEMBER_FAILED);
        });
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

    private static void complete(MinecraftServer server, Entry entry, Connection connection) {
        if (current(server, entry) && !entry.completed && entry.approved && entry.acknowledged && connection.isConnected()) {
            entry.completed = true;
            entry.listener.completeTask(TASK);
        }
    }
    private static synchronized void playing(MinecraftServer server, Connection connection) {
        Entry entry = entry(server, connection);
        if (entry != null && current(server, entry) && entry.completed && entry.binding != null) entry.binding.changed().accept(PeerStage.PLAYING);
    }
    private static boolean current(MinecraftServer server, Entry entry) {
        var context = HostedServerContexts.get(server);
        return context != null && (entry.binding == null ? entry.challengeKey.equals(context.session())
            : !entry.binding.revoked().get() && RelayBindings.current(server, context, entry.binding.epoch()));
    }
    public static void revokeRelay(MinecraftServer server, RelayEpoch epoch) {
        java.util.List<java.util.Map.Entry<Connection, Entry>> revoked = new java.util.ArrayList<>();
        synchronized (HostedAdmissions.class) {
            var entries = ENTRIES.get(server);
            if (entries != null) entries.entrySet().removeIf(item -> {
                if (item.getValue().binding == null || !item.getValue().binding.epoch().equals(epoch)) return false;
                revoked.add(java.util.Map.entry(item.getKey(), item.getValue())); return true;
            });
        }
        for (var item : revoked) {
            item.getKey().disconnect(Component.translatable("hosting.veiled.admission_failed"));
            item.getValue().binding.changed().accept(PeerStage.CLOSED);
        }
    }
    public static synchronized void disconnected(MinecraftServer server, Connection connection) {
        var entries = ENTRIES.get(server);
        Entry removed = entries == null ? null : entries.remove(connection);
        if (removed != null && removed.binding != null) removed.binding.changed().accept(PeerStage.CLOSED);
    }
    public static synchronized void tick(MinecraftServer server) {
        var entries = ENTRIES.get(server);
        if (entries == null) return;
        for (var item : List.copyOf(entries.entrySet())) {
            if (!item.getKey().isConnected() || !item.getValue().completed
                    && System.nanoTime() - item.getValue().started >= Duration.ofSeconds(90).toNanos()) {
                item.getKey().disconnect(Component.translatable("hosting.veiled.admission_timeout"));
                disconnected(server, item.getKey());
            }
        }
    }
    public static synchronized void locked(MinecraftServer server, boolean locked) {
        if (locked || STORAGE_DRAINS.containsKey(server)) LOCKED.add(server);
        else {
            LOCKED.remove(server);
            server.execute(() -> {
                synchronized (HostedAdmissions.class) {
                    if (LOCKED.contains(server)) return;
                    var entries=ENTRIES.get(server);
                    if (entries!=null) for (var item:entries.entrySet()) complete(server, item.getValue(),item.getKey());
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

        var entries = ENTRIES.remove(server);
        APPROVED.remove(server);
        ADMITTED.remove(server);
        TRUST_SAVES.remove(server);
        PeerBindingRegistry.clear(server);
        if (entries != null) for (var item : entries.entrySet()) {
            try {
                item.getKey().disconnect(Component.translatable("hosting.veiled.stopped"));
                if (item.getValue().binding != null) item.getValue().binding.changed().accept(PeerStage.CLOSED);
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not close a pending hosted admission during shutdown", failure);
            }
        }
    }

    public static synchronized CompletableFuture<Void> beginStorageShutdown(MinecraftServer server) {
        stop(server);
        return STORAGE_DRAINS.get(server).copy();
    }

    public static CompletableFuture<Void> release(MinecraftServer server) {
        var drained = beginStorageShutdown(server);
        RelayBindings.release(server);
        return drained;
    }

    public static synchronized boolean finishRelease(MinecraftServer server, HostedServerContext context) {
        var drained = STORAGE_DRAINS.get(server);
        if (drained == null || !drained.isDone() || drained.isCompletedExceptionally()
                || !HostedServerContexts.releaseIfCurrent(server, context)) return false;

        SAVES.remove(server);
        STORAGE_DRAINS.remove(server);
        LOCKED.remove(server);
        return true;
    }

    private static Entry entry(MinecraftServer server, Connection connection) {
        var entries = ENTRIES.get(server);
        return entries == null ? null : entries.get(connection);
    }
}
