package net.methanium.veiled.infrastructure.voice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;
import net.methanium.veiled.spatial.SpatialContextId;

/** One immutable server generation, including exact Minecraft connection-object bindings. */
public record SpatialVoiceSnapshot(UUID serverId, Map<Object, Endpoint> connections,
        Map<SpatialContextId, Contribution> contributions, Set<UUID> muted, RoomVoiceRoutingSnapshot room,
        Map<SpatialContextId, Integer> candidateDistances) {
    public SpatialVoiceSnapshot(UUID serverId, Map<Object, Endpoint> connections,
            Map<SpatialContextId, Contribution> contributions, Set<UUID> muted, RoomVoiceRoutingSnapshot room) {
        this(serverId, connections, contributions, muted, room, distances(connections, contributions));
    }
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
        public boolean mayTransmit() { return status == Status.ACTIVE; }
    }
    public record Contribution(AcousticVoiceSnapshot acoustics, Map<UUID, Long> epochs) {
        public Contribution { epochs = Map.copyOf(epochs); }
        boolean current(Endpoint endpoint) { return Long.valueOf(endpoint.epoch()).equals(epochs.get(endpoint.playerId())); }
    }
    public SpatialVoiceSnapshot {
        connections = java.util.Collections.unmodifiableMap(new java.util.IdentityHashMap<>(connections));
        contributions = Map.copyOf(contributions);
        muted = Set.copyOf(muted);
        candidateDistances = Map.copyOf(candidateDistances);
    }

    private static Map<SpatialContextId, Integer> distances(Map<Object, Endpoint> connections,
            Map<SpatialContextId, Contribution> contributions) {
        var result = new java.util.HashMap<SpatialContextId, Integer>();
        contributions.forEach((id, contribution) -> {
            boolean observers = connections.values().stream().anyMatch(endpoint -> endpoint.status() == Status.ACTIVE
                && id.equals(endpoint.contextId()) && contribution.current(endpoint) && endpoint.role() != Role.PARTICIPANT);
            int terminalDistance = contribution.acoustics().mixes().values().stream().flatMap(mixes -> mixes.values().stream())
                .mapToInt(net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceMix::outerCost).max().orElse(0);
            result.put(id, terminalDistance > 0 ? terminalDistance : observers ? net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.OBSERVER.maxCost()
                : net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile.PARTICIPANT.maxCost());
        });
        return result;
    }

    public int candidateDistance(Endpoint source) {
        if (!source.mayTransmit() || source.contextId() == null) return 0;
        var contribution = contributions.get(source.contextId());
        return contribution != null && contribution.current(source) ? candidateDistances.getOrDefault(source.contextId(), 0) : 0;
    }

    public Endpoint endpoint(Object player) { return connections.get(player); }

    public Decision proximity(Object speaker, Object listener) {
        var from = endpoint(speaker);
        var to = endpoint(listener);
        if (from == null || to == null) return Decision.DENY;
        if (muted.contains(from.playerId())) return Decision.DENY;
        if (!from.managed() && !to.managed()) return Decision.PASS_THROUGH;
        if (!from.mayTransmit() || to.status() != Status.ACTIVE || from.contextId() == null || !from.contextId().equals(to.contextId())) return Decision.DENY;
        var frame = contributions.get(from.contextId());
        boolean terminalPair = frame != null && frame.acoustics().mixes().getOrDefault(from.playerId(), Map.of()).containsKey(to.playerId());
        if (!terminalPair && !VoiceAudiencePolicy.maySend(from.role(), to.role())) return Decision.DENY;
        if (frame == null || !frame.current(from) || !frame.current(to)
                || frame.acoustics().pending(from.playerId(), VoiceAudiencePolicy.listeningProfile(to.role()))) return Decision.DENY;
        return frame.acoustics().canHear(from.playerId(), to.playerId()) ? Decision.ALLOW : Decision.DENY;
    }
}
