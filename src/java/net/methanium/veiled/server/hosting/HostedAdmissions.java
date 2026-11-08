package net.methanium.veiled.server.hosting;

import com.mojang.authlib.GameProfile;
import java.io.*;
import java.time.Duration;
import java.util.*;
import net.fabricmc.fabric.api.networking.v1.*;
import net.methanium.veiled.hosting.protocol.*;
import net.methanium.veiled.mixin.HostingCommonConnectionAccess;
import net.methanium.veiled.network.payload.hosting.*;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.Packet;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.network.*;

public final class HostedAdmissions {
    public record Pending(UUID id, UUID accountId, String name) {}
    private static final ConfigurationTask.Type TASK = new ConfigurationTask.Type("veiled:private_admission");
    private static final Map<MinecraftServer, IdentityHashMap<Connection, Entry>> ENTRIES = new IdentityHashMap<>();
    private static final Map<MinecraftServer, Set<UUID>> APPROVED = new IdentityHashMap<>();
    private static final Set<MinecraftServer> LOCKED = Collections.newSetFromMap(new IdentityHashMap<>());
    private static final Map<MinecraftServer,net.methanium.veiled.world.WorldIoExecutor> SAVES=new IdentityHashMap<>();
    private static final class Entry {
        final UUID id = UUID.randomUUID();
        final long started = System.nanoTime();
        final PeerBindingRegistry.Binding binding;
        GameProfile verified;
        ServerConfigurationPacketListenerImpl listener;
        boolean acknowledged, approved, completed;
        Entry(PeerBindingRegistry.Binding binding) { this.binding = binding; }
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
        if (entries.containsKey(connection) || entries.size() >= 32 || LOCKED.contains(server)) return false;
        var binding = PeerBindingRegistry.consume(server, connection.getRemoteAddress());
        if (context.sharingMode() == SharingMode.INTERNET_ONLY && binding == null) return false;
        entries.put(connection, new Entry(binding));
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

    private static synchronized void configure(MinecraftServer server, Connection connection, ServerConfigurationPacketListenerImpl listener) {
        Entry entry = entry(server, connection);
        var context = HostedServerContexts.get(server);
        if (context == null || entry == null || entry.verified == null || !connection.isConnected() || LOCKED.contains(server)
                || !ServerConfigurationNetworking.canSend(listener, HostingChallengePayload.TYPE)) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            return;
        }
        entry.listener = listener;
        var approved = APPROVED.computeIfAbsent(server, ignored -> new HashSet<>(context.approvedPlayers()));
        entry.approved = context.admissionPolicy() == AdmissionPolicy.CODE_ONLY || approved.contains(entry.verified.id());
        if (context.admissionPolicy() == AdmissionPolicy.APPROVED_PLAYERS && !entry.approved) {
            listener.disconnect(Component.translatable("hosting.veiled.not_approved"));
            return;
        }
        try {
            byte[] challenge = HostingProtocol.encode(out -> {
                HostingProtocol.session(out, context.session());
                HostingProtocol.text(out, context.selectedMap().archiveSha256(), 64);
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
        if (LOCKED.contains(server)) {
            listener.disconnect(Component.translatable("hosting.veiled.admission_failed"));
            return;
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(response))) {
            if (!HostingProtocol.session(in).equals(context.session())
                    || !HostingProtocol.text(in,64).equals(context.selectedMap().archiveSha256())
                    || !HostingProtocol.compatibility(net.minecraft.SharedConstants.getCurrentVersion().name()).accepts(HostingProtocol.compatibility(in),
                        entry.binding == null ? JoinRoute.DIRECT_LAN : JoinRoute.RELAY)) throw new IOException("Incompatible session");
            HostingProtocol.end(in);
            entry.acknowledged = true;
            complete(entry, connection);
        } catch (IOException | IllegalArgumentException invalid) { listener.disconnect(Component.translatable("hosting.veiled.incompatible")); }
    }

    public static synchronized List<Pending> pending(MinecraftServer server) {
        var entries = ENTRIES.get(server);
        return entries == null ? List.of() : entries.values().stream().filter(entry -> entry.listener != null && !entry.approved && entry.verified != null)
            .map(entry -> new Pending(entry.id, entry.verified.id(), entry.verified.name())).toList();
    }

    public static void decide(MinecraftServer server, UUID admission, boolean accept) {
        server.execute(() -> {
            synchronized (HostedAdmissions.class) {
                var context = HostedServerContexts.get(server);
                if (context == null || LOCKED.contains(server)) return;
                var owner = server.getPlayerList().getPlayer(context.owner());
                if (owner == null || !((HostingCommonConnectionAccess) owner.connection).veiled$connection().isMemoryConnection()) return;
                var entries = ENTRIES.get(server);
                if (entries == null) return;
                for (var item : entries.entrySet()) {
                    Entry entry = item.getValue();
                    if (!entry.id.equals(admission) || entry.listener == null || entry.verified == null
                            || entry.approved || entry.completed || !item.getKey().isConnected()) continue;
                    if (!accept) entry.listener.disconnect(Component.translatable("hosting.veiled.rejected"));
                    else {
                        var accounts=APPROVED.computeIfAbsent(server,ignored -> new HashSet<>(context.approvedPlayers()));
                        if (!accounts.contains(entry.verified.id()) && accounts.size()>=1024) {
                            entry.listener.disconnect(Component.translatable("hosting.veiled.admission_failed")); return;
                        }
                        entry.approved = true;
                        accounts.add(entry.verified.id());
                        var approved=Set.copyOf(APPROVED.get(server));
                        SAVES.computeIfAbsent(server,ignored -> new net.methanium.veiled.world.WorldIoExecutor("Veiled-Approved-Players",32))
                            .run(() -> ApprovedPlayersStore.save(context.storage().profileRoot(),approved)).exceptionally(failure -> {
                                net.methanium.veiled.Veiled.LOGGER.error("Could not persist approved private-session accounts",failure); return null;
                            });
                        complete(entry, item.getKey());
                    }
                    return;
                }
            }
        });
    }

    private static void complete(Entry entry, Connection connection) {
        if (!entry.completed && entry.approved && entry.acknowledged && connection.isConnected()) {
            entry.completed = true;
            entry.listener.completeTask(TASK);
        }
    }
    private static synchronized void playing(MinecraftServer server, Connection connection) {
        Entry entry = entry(server, connection);
        if (entry != null && entry.completed && entry.binding != null) entry.binding.changed().accept(PeerStage.PLAYING);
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
    public static synchronized void locked(MinecraftServer server, boolean locked) { if (locked) LOCKED.add(server); else LOCKED.remove(server); }
    public static synchronized boolean locked(MinecraftServer server) { return LOCKED.contains(server); }
    public static synchronized void stop(MinecraftServer server) {
        LOCKED.add(server);
        var entries = ENTRIES.remove(server);
        if (entries != null) for (var item : entries.entrySet()) {
            item.getKey().disconnect(Component.translatable("hosting.veiled.stopped"));
            if (item.getValue().binding != null) item.getValue().binding.changed().accept(PeerStage.CLOSED);
        }
        APPROVED.remove(server);
        var saves=SAVES.get(server); if (saves!=null) saves.close();
        PeerBindingRegistry.clear(server);
    }
    public static void release(MinecraftServer server) {
        net.methanium.veiled.world.WorldIoExecutor saves;
        synchronized (HostedAdmissions.class) {
            stop(server);
            LOCKED.remove(server);
            saves=SAVES.remove(server);
        }
        if (saves!=null) saves.drain().handle((ignored,failure) -> null).join();
    }
    private static Entry entry(MinecraftServer server, Connection connection) {
        var entries = ENTRIES.get(server);
        return entries == null ? null : entries.get(connection);
    }
}
