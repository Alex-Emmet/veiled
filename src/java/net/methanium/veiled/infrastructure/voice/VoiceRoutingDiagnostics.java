package net.methanium.veiled.infrastructure.voice;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;

// Derived only on demand. Routing never reads this diagnostic graph.
public record VoiceRoutingDiagnostics(List<Endpoint> endpoints, List<Pair> pairs) {
    public record Endpoint(UUID server, SpatialVoiceSnapshot.Endpoint member) {}
    public record Pair(Endpoint speaker, Endpoint listener) {}

    public VoiceRoutingDiagnostics {
        endpoints = List.copyOf(endpoints);
        pairs = List.copyOf(pairs);
    }

    public static VoiceRoutingDiagnostics capture(Map<UUID, SpatialVoiceSnapshot> servers) {
        var endpoints = new ArrayList<Endpoint>();
        var pairs = new ArrayList<Pair>();
        servers.forEach((id, snapshot) -> snapshot.connections().forEach((source, speaker) -> {
            var endpoint = new Endpoint(id, speaker);
            endpoints.add(endpoint);
            snapshot.connections().forEach((target, listener) -> {
                if (snapshot.proximity(source, target) == SpatialVoiceSnapshot.Decision.ALLOW)
                    pairs.add(new Pair(endpoint, new Endpoint(id, listener)));
            });
        }));
        return new VoiceRoutingDiagnostics(endpoints, pairs);
    }
}
