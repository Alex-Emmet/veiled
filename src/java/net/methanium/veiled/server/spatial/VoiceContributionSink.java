package net.methanium.veiled.server.spatial;

import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticEndpointSample;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;

public interface VoiceContributionSink extends AutoCloseable {
    record Permission(long audienceRevision, long policyRevision, boolean terminal) {}

    void replace(AcousticVoiceSnapshot snapshot, Map<UUID, Long> membershipEpochs);
    default void replace(AcousticVoiceSnapshot snapshot, Map<UUID, Long> membershipEpochs, Permission permission,
            AcousticEndpointSample sample) {
        replace(snapshot, membershipEpochs);
    }
    default Permission permission() { return new Permission(0, 0, false); }
    default void beginTerminal() {}

    @Override void close();
}
