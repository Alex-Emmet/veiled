package net.methanium.veiled.server.spatial;

import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.runtime.AcousticVoiceSnapshot;

public interface VoiceContributionSink extends AutoCloseable {
    void replace(AcousticVoiceSnapshot snapshot, Map<UUID, Long> membershipEpochs);
    @Override void close();
}
