package net.methanium.veiled.server.spatial;

import java.util.*;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEndpointSample;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.infrastructure.voice.RoomVoiceRoutingSnapshot;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot;
import net.methanium.veiled.infrastructure.voice.SpatialVoiceSnapshot.*;
import net.methanium.veiled.infrastructure.voice.VeiledVoiceRouting;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class VoiceRoutingRegistry implements AutoCloseable {
    private static final Map<MinecraftServer, VoiceRoutingRegistry> servers = new IdentityHashMap<>();
    public static VoiceRoutingRegistry forServer(MinecraftServer server) {
        if (!server.isSameThread()) throw new IllegalStateException("Voice registry requires the server thread");
        return servers.computeIfAbsent(server, value -> new VoiceRoutingRegistry(value::isSameThread));
    }
    public static void closeServer(MinecraftServer server) {
        var registry = servers.remove(server);
        if (registry != null) registry.close();
    }

    private final UUID serverId = UUID.randomUUID();
    private final java.util.function.BooleanSupplier owningThread;
    private final Map<Object, Endpoint> connections = new IdentityHashMap<>();
    private final Map<SpatialContextId, Lease> owners = new HashMap<>();
    private final Map<SpatialContextId, Contribution> contributions = new HashMap<>();
    private Set<UUID> muted = Set.of();
    private RoomVoiceRoutingSnapshot room = RoomVoiceRoutingSnapshot.publicLobby();
    private long policyRevision;
    private long epoch;
    private boolean closed;

    public VoiceRoutingRegistry(java.util.function.BooleanSupplier owningThread) {
        this.owningThread = owningThread;
    }

    private void requireThread() {
        if (!owningThread.getAsBoolean()) throw new IllegalStateException("Voice mutation outside server thread");
    }

    public VoiceContributionLease open(SpatialContextId id) {
        requireThread();
        if (closed || owners.containsKey(id)) throw new IllegalStateException("Voice context already owned or server closed");
        var lease = new Lease(id);
        owners.put(id, lease);
        publish();
        return lease;
    }

    private final class Lease implements VoiceContributionLease, VoiceContributionSink {
        private final SpatialContextId id;
        private boolean retired;
        private long audienceRevision = ++epoch;
        private boolean terminal;

        private Lease(SpatialContextId id) { this.id = Objects.requireNonNull(id); }
        @Override public Permission permission() {
            requireThread();
            return new Permission(audienceRevision, policyRevision, terminal);
        }
        @Override public void beginTerminal() {
            requireThread();
            if (closed || retired || terminal) return;
            terminal = true;
            invalidate();
            publish();
        }
        private void invalidate() {
            audienceRevision = ++epoch;
            contributions.computeIfPresent(id, (context, contribution) -> contribution.revokeVoice());
        }
        @Override public VoiceContributionSink sink() { return this; }
        @Override public void replace(AcousticVoiceSnapshot snapshot, Map<UUID, Long> epochs) {
            replace(snapshot, epochs, permission(), null);
        }
        @Override public void replace(AcousticVoiceSnapshot snapshot, Map<UUID, Long> epochs, Permission permission,
                AcousticEndpointSample sample) {
            requireThread();
            if (closed || retired || !permission().equals(permission)) return;
            contributions.put(id, new Contribution(snapshot, epochs, sample, terminal, true));
            publish();
        }
        @Override public void close() {
            requireThread();
            if (retired) return;
            retired = true;
            if (!owners.remove(id, this)) return;
            audienceRevision = ++epoch;
            contributions.remove(id);
            connections.replaceAll((player, member) -> id.equals(member.contextId())
                ? new Endpoint(member.playerId(), member.connectionId(), id, ++epoch, Status.TRANSITIONING, member.role()) : member);
            publish();
        }
    }

    public long attach(Object connection, UUID playerId, SpatialContextId context, Status status, Role role) {
        long attached = attachWithoutPublication(connection, playerId, context, status, role);
        publish();
        return attached;
    }

    private long attachWithoutPublication(Object connection, UUID playerId, SpatialContextId context, Status status, Role role) {
        requireThread();
        Objects.requireNonNull(connection); Objects.requireNonNull(playerId); Objects.requireNonNull(status); Objects.requireNonNull(role);
        if ((status == Status.ACTIVE || status == Status.PENDING) && context == null) throw new IllegalArgumentException("Active voice membership requires a context");
        if (closed) throw new IllegalStateException("Voice server is closed");
        var old = connections.get(connection);
        if (old != null) audienceChanged(old.contextId());
        if (context != null && (old == null || !context.equals(old.contextId()))) audienceChanged(context);
        connections.entrySet().removeIf(entry -> {
            if (entry.getKey() == connection || !entry.getValue().playerId().equals(playerId)) return false;
            audienceChanged(entry.getValue().contextId());
            return true;
        });
        var next = new Endpoint(playerId, old == null ? UUID.randomUUID() : old.connectionId(), context, ++epoch, status, role);
        connections.put(connection, next);
        return next.epoch();
    }

    public void unmanaged(ServerPlayer player) {
        attach(player, player.getUUID(), null, Status.UNMANAGED, Role.PARTICIPANT);
    }
    public void transitioning(ServerPlayer player) {
        attach(player, player.getUUID(), null, Status.TRANSITIONING, Role.PARTICIPANT);
    }
    public void disconnect(ServerPlayer player) {
        requireThread();
        var member = connections.remove(player);
        if (member == null) return;
        audienceChanged(member.contextId());
        publish();
    }

    private void audienceChanged(SpatialContextId id) {
        var lease = owners.get(id);
        if (lease != null) lease.invalidate();
    }

    public void mute(Set<UUID> values) {
        requireThread();
        if (muted.equals(values)) return;
        muted = Set.copyOf(values);
        policyChanged();
    }

    public void room(RoomVoiceRoutingSnapshot value) {
        requireThread();
        if (room.equals(value)) return;
        room = Objects.requireNonNull(value);
        policyChanged();
    }

    private void policyChanged() {
        policyRevision++;
        contributions.replaceAll((context, contribution) -> contribution.revokeVoice());
        publish();
    }

    public VoiceAudience synchronize(SpatialContextId id, Collection<ServerPlayer> players,
            Collection<ServerPlayer> observers, Collection<ServerPlayer> administrators) {
        requireThread();
        long before = epoch;
        var epochs = new HashMap<UUID, Long>();
        var groups = List.of(players, observers, administrators);
        var roles = List.of(Role.PARTICIPANT, Role.OBSERVER, Role.ADMINISTRATOR);
        for (int i = 0; i < groups.size(); i++) for (var player : groups.get(i)) {
            if (epochs.containsKey(player.getUUID())) throw new IllegalArgumentException("Overlapping voice audience");
            var member = connections.get(player);
            var role = roles.get(i);
            if (member == null || !id.equals(member.contextId()) || member.status() != Status.ACTIVE || member.role() != role) {
                attachWithoutPublication(player, player.getUUID(), id, Status.ACTIVE, role);
                member = connections.get(player);
            }
            epochs.put(player.getUUID(), member.epoch());
        }
        connections.replaceAll((player, member) -> {
            if (!id.equals(member.contextId()) || member.status() == Status.TRANSITIONING || epochs.containsKey(member.playerId()))
                return member;
            audienceChanged(id);
            return new Endpoint(member.playerId(), member.connectionId(), id, ++epoch, Status.TRANSITIONING, member.role());
        });
        if (epoch != before) publish();
        return new VoiceAudience(List.copyOf(players), List.copyOf(observers), List.copyOf(administrators), epochs);
    }

    public SpatialVoiceSnapshot snapshot() { return new SpatialVoiceSnapshot(serverId, connections, contributions, muted, room); }
    private void publish() {
        if (closed) return;
        VeiledVoiceRouting.publish(serverId, snapshot());
    }
    @Override public void close() {
        requireThread();
        if (closed) return;
        closed = true;
        owners.clear(); contributions.clear(); connections.clear();
        VeiledVoiceRouting.remove(serverId);
    }
}
