package net.methanium.veiled.infrastructure.voice;

import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEndpointSample;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticListeningProfile;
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
    public record Contribution(AcousticVoiceSnapshot acoustics, Map<UUID, Long> epochs, AcousticEndpointSample sample,
            boolean terminalVoiceAllowed, boolean voiceCurrent) {
        public Contribution(AcousticVoiceSnapshot acoustics, Map<UUID, Long> epochs) {
            this(acoustics, epochs, null, false, true);
        }
        public Contribution { epochs = Map.copyOf(epochs); }
        boolean current(Endpoint endpoint) { return Long.valueOf(endpoint.epoch()).equals(epochs.get(endpoint.playerId())); }
        public boolean fresh() { return sample == null || sample.freshAt(System.nanoTime()); }
        public boolean availableForVoice() { return voiceCurrent && fresh(); }

        public Contribution revokeVoice() {
            return voiceCurrent ? new Contribution(acoustics, epochs, sample, terminalVoiceAllowed, false) : this;
        }
    }
    public SpatialVoiceSnapshot {
        connections = java.util.Collections.unmodifiableMap(new java.util.IdentityHashMap<>(connections));
        contributions = Map.copyOf(contributions);
        muted = Set.copyOf(muted);
        candidateDistances = Map.copyOf(candidateDistances);
    }

    private static Map<SpatialContextId, Integer> distances(Map<Object, Endpoint> connections,
            Map<SpatialContextId, Contribution> contributions) {
        var observerContexts = new java.util.HashSet<SpatialContextId>();
        for (var endpoint : connections.values()) {
            if (endpoint.status() != Status.ACTIVE || endpoint.role() == Role.PARTICIPANT) continue;
            var contribution = contributions.get(endpoint.contextId());
            if (contribution != null && contribution.current(endpoint)) observerContexts.add(endpoint.contextId());
        }

        var result = new java.util.HashMap<SpatialContextId, Integer>();
        contributions.forEach((id, contribution) -> {
            int terminalDistance = contribution.acoustics().terminalDistance();
            var profile = observerContexts.contains(id) ? AcousticListeningProfile.OBSERVER : AcousticListeningProfile.PARTICIPANT;
            result.put(id, terminalDistance > 0 ? terminalDistance : profile.maxCost());
        });
        return result;
    }

    public int candidateDistance(Endpoint source) {
        if (!source.mayTransmit() || source.contextId() == null) return 0;
        var contribution = contributions.get(source.contextId());
        return contribution != null && contribution.availableForVoice() && contribution.current(source)
            ? candidateDistances.getOrDefault(source.contextId(), 0) : 0;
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
        if (frame == null || !frame.availableForVoice() || !frame.current(from) || !frame.current(to)) return Decision.DENY;
        if (!frame.terminalVoiceAllowed() && !VoiceAudiencePolicy.maySend(from.role(), to.role())) return Decision.DENY;
        if (frame.acoustics().pending(from.playerId(), VoiceAudiencePolicy.listeningProfile(to.role()))) return Decision.DENY;
        return frame.acoustics().canHear(from.playerId(), to.playerId()) ? Decision.ALLOW : Decision.DENY;
    }
}
