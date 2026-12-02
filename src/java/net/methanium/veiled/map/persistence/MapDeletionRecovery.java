package net.methanium.veiled.map.persistence;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;

public final class MapDeletionRecovery {
    public record Artifact(String templateId, long revision) {}
    private final MapRepository maps;
    private final WorldTemplateStore templateStore;
    private final AcousticArtifactStore acousticArtifacts;
    private final MapDeletionTransactionStore deletionTransactions;
    private final MapSaveTransactionStore saveTransactions;
    private final SpatialArtifactPins pins;
    public MapDeletionRecovery(MapRepository maps, WorldTemplateStore templates, AcousticArtifactStore acoustics,
            MapDeletionTransactionStore deletions, MapSaveTransactionStore saves, SpatialArtifactPins pins) {
        this.maps = maps; templateStore = templates; acousticArtifacts = acoustics;
        deletionTransactions = deletions; saveTransactions = saves; this.pins = pins;
    }
    public java.util.List<Artifact> recover() {
        var invalidated = new java.util.ArrayList<Artifact>();
        java.util.List<net.methanium.veiled.map.persistence.MapDeletionTransaction> deletions;
        try { deletions = deletionTransactions.loadAll(); }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map deletion recovery is blocked. Tombstones and artifacts were retained", failure);
            return java.util.List.copyOf(invalidated);
        }
        MapSaveTransactionStore.LoadReport saveJournal;
        try { saveJournal = saveTransactions.loadIdentities(); }
        catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map deletion cleanup is blocked because the save journal cannot be inspected; tombstones were retained",
                failure);
            return java.util.List.copyOf(invalidated);
        }
        for (var deletion : deletions) {
            boolean quarantined = deletion.quarantineId() != null
                && maps.deletionQuarantineExists(deletion.mapId(), deletion.quarantineId());
            if (deletion.stage() == net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.PREPARED) {
                boolean metadataPresent = maps.metadataDirectoryExists(deletion.mapId());
                if (deletion.quarantineId() == null) {
                    if (metadataPresent) {
                        deletionTransactions.delete(deletion.mapId());
                        continue;
                    }
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Legacy map deletion {} has no recovery identity and missing metadata; retaining its tombstone",
                        deletion.mapId());
                    continue;
                }
                if (metadataPresent && !quarantined) {
                    deletionTransactions.delete(deletion.mapId());
                    continue;
                }
                if (metadataPresent || !quarantined) {
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Map deletion {} has an ambiguous metadata move; retaining its tombstone",
                        deletion.mapId());
                    continue;
                }
                deletion = new net.methanium.veiled.map.persistence.MapDeletionTransaction(deletion.mapId(),
                    deletion.templateId(), deletion.artifactRevisions(),
                    net.methanium.veiled.map.persistence.MapDeletionTransaction.Stage.METADATA_REMOVED,
                    deletion.quarantineId());
                deletionTransactions.save(deletion);
            }
            if (!maps.loadProblems().isEmpty()) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} while map-loading problems remain", deletion.mapId());
                continue;
            }
            if (!saveJournal.problems().isEmpty()) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} while the save transaction journal has unreadable entries",
                    deletion.mapId());
                continue;
            }
            String deletionTemplateId = deletion.templateId();
            boolean referenced = pins.references(deletion.templateId()) || maps.referencesTemplate(deletion.templateId())
                || saveJournal.transactions().stream().anyMatch(transaction -> transaction.templateId().equals(deletionTemplateId));
            if (referenced) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Cannot clean deleted map {} because template {} remains referenced", deletion.mapId(), deletion.templateId());
                continue;
            }
            boolean cleanupFailed = false;
            for (long revision : deletion.artifactRevisions()) {
                try {
                    templateStore.delete(deletion.templateId(), revision);
                    templateStore.matchVariants().delete(deletion.templateId(), revision);
                    acousticArtifacts.delete(deletion.templateId(), revision);
                    acousticArtifacts.navigationArtifacts().delete(deletion.templateId(), revision);
                    invalidated.add(new Artifact(deletion.templateId(), revision));
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error("Could not finish map deletion cleanup for {}@{}",
                        deletion.templateId(), revision, failure);
                    cleanupFailed = true;
                    break;
                }
            }
            if (!cleanupFailed) {
                try {
                    if (deletion.quarantineId() != null)
                        maps.removeDeletionQuarantine(deletion.mapId(), deletion.quarantineId());
                    deletionTransactions.delete(deletion.mapId());
                } catch (RuntimeException failure) {
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Could not remove quarantined metadata for deleted map {}", deletion.mapId(), failure);
                }
            }
        }
        return java.util.List.copyOf(invalidated);
    }
}
