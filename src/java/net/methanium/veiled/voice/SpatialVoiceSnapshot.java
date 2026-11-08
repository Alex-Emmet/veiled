package net.methanium.veiled.voice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.acoustic.AcousticVoiceSnapshot;
import net.methanium.veiled.spatial.SpatialContextId;

/** One immutable server generation, including exact Minecraft connection-object bindings. */
public record SpatialVoiceSnapshot(UUID serverId, Map<Object, Endpoint> connections,
        Map<SpatialContextId, Contribution> contributions, Set<UUID> muted, RoomVoiceRoutingSnapshot room) {
    public SpatialVoiceSnapshot(UUID serverId, Map<Object, Endpoint> connections,
            Map<SpatialContextId, Contribution> contributions, Set<UUID> muted) {
        this(serverId, connections, contributions, muted, RoomVoiceRoutingSnapshot.publicLobby());
    }
    public enum Status { UNMANAGED, PENDING, ACTIVE, TRANSITIONING }
    public enum Role { PARTICIPANT, OBSERVER, ADMINISTRATOR }
    public enum Decision { ALLOW, DENY, PASS_THROUGH }
    public record Endpoint(UUID playerId, UUID connectionId, SpatialContextId contextId,
            long epoch, Status status, Role role) {
        public boolean managed() { return status != Status.UNMANAGED; }
        public boolean mayTransmit() { return status == Status.ACTIVE && role != Role.OBSERVER; }
    }
    public record Contribution(AcousticVoiceSnapshot acoustics, Map<UUID, Long> epochs) {
        public Contribution { epochs = Map.copyOf(epochs); }
        boolean current(Endpoint endpoint) { return Long.valueOf(endpoint.epoch()).equals(epochs.get(endpoint.playerId())); }
    }
    public SpatialVoiceSnapshot {
        connections = java.util.Collections.unmodifiableMap(new java.util.IdentityHashMap<>(connections));
        contributions = Map.copyOf(contributions);
        muted = Set.copyOf(muted);
    }

    public Endpoint endpoint(Object player) { return connections.get(player); }

    public Decision proximity(Object speaker, Object listener) {
        var from = endpoint(speaker);
        var to = endpoint(listener);
        if (from == null || to == null) return Decision.DENY;
        if (muted.contains(from.playerId())) return Decision.DENY;
        if (!from.managed() && !to.managed()) return Decision.PASS_THROUGH;
        if (!from.mayTransmit() || to.status() != Status.ACTIVE || !from.contextId().equals(to.contextId())) return Decision.DENY;
        var frame = contributions.get(from.contextId());
        if (frame == null || !frame.current(from) || !frame.current(to)
                || frame.acoustics().pendingSources().contains(from.playerId())) return Decision.DENY;
        return frame.acoustics().canHear(from.playerId(), to.playerId()) ? Decision.ALLOW : Decision.DENY;
    }
}
