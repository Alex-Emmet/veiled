package net.methanium.veiled.server.spatial;

public interface VoiceContributionLease extends AutoCloseable {
    VoiceContributionSink sink();
    @Override void close();
}
