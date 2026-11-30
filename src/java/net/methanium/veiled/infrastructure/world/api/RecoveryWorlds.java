package net.methanium.veiled.infrastructure.world.api;

import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;

public interface RecoveryWorlds {
    SpatialArtifactPins artifactPins();
    void invalidatePublishedAcoustics(String templateId, long revision);
    default void invalidateTemplateAvailability() {}
}
