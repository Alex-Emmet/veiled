package net.methanium.veiled.map.persistence;

import java.util.List;

public record MapDeletionTransaction(String mapId, String templateId, List<Long> artifactRevisions, Stage stage,
        String quarantineId) {
    public enum Stage { PREPARED, METADATA_REMOVED }

    public MapDeletionTransaction {
        artifactRevisions = List.copyOf(artifactRevisions);
    }
}
