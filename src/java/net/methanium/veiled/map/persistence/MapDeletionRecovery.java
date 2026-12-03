package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport.Blocker;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport.Disposition;
import net.methanium.veiled.map.persistence.DeletionRecoveryReport.Entry;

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
        this.maps = maps;
        templateStore = templates;
        acousticArtifacts = acoustics;
        deletionTransactions = deletions;
        saveTransactions = saves;
        this.pins = pins;
    }

    public DeletionRecoveryReport recover(String requestedMapId) {
        return recover(requestedMapId, Map.of());
    }

    public DeletionRecoveryReport recover(String requestedMapId, Map<String, Entry> retained) {
        var journal = deletionTransactions.load();
        var invalidated = new ArrayList<Artifact>();
        var entries = new LinkedHashMap<String, Entry>();
        for (var deletion : journal.transactions()) {
            if (requestedMapId != null && !requestedMapId.equals(deletion.mapId())) continue;

            var entry = reconcile(deletion, journal, invalidated);
            entries.put(deletion.mapId(), entry);
            if (entry.disposition() == Disposition.RETAINED) {
                Veiled.LOGGER.warn("Map deletion {} retained with blocker {}", entry.mapId(), entry.blocker());
            }
        }
        for (var attempt : retained.values()) {
            if ((requestedMapId == null || requestedMapId.equals(attempt.mapId()))
                    && !entries.containsKey(attempt.mapId())
                    && journal.problems().stream().noneMatch(problem -> problem.mapId() == null || problem.mapId().equals(attempt.mapId()))) {
                entries.put(attempt.mapId(), reconcileMissing(attempt));
            }
        }
        for (var problem : journal.problems()) {
            Veiled.LOGGER.warn("Map deletion journal {} could not be read: {}", problem.fileName(), problem.diagnostic());
        }
        return new DeletionRecoveryReport(invalidated, entries, journal.problems());
    }

    private Entry reconcile(MapDeletionTransaction deletion, MapDeletionTransactionStore.LoadReport journal,
            List<Artifact> invalidated) {
        var mapId = deletion.mapId();
        var templateId = deletion.templateId();
        var quarantine = deletion.quarantineId();
        boolean metadataRemoved = false;
        try {
            boolean metadataPresent = maps.checkedDeletionMetadataExists(mapId);
            if (deletion.stage() == MapDeletionTransaction.Stage.PREPARED) {
                boolean quarantined = quarantine != null && maps.checkedDeletionQuarantineExists(mapId, quarantine);
                if (metadataPresent && !quarantined) {
                    deletionTransactions.delete(mapId);
                    return entry(deletion, Disposition.CANCELLED_BEFORE_METADATA_MOVE, false, null);
                }
                if (metadataPresent || !quarantined) {
                    return entry(deletion, Disposition.RETAINED, false, Blocker.AMBIGUOUS_METADATA_MOVE);
                }

                maps.confirmDeletionMove(quarantine);
                metadataRemoved = true;
                deletionTransactions.save(new MapDeletionTransaction(mapId, templateId, deletion.artifactRevisions(),
                    MapDeletionTransaction.Stage.METADATA_REMOVED, quarantine));
            } else if (metadataPresent) {
                return entry(deletion, Disposition.RETAINED, false, Blocker.AMBIGUOUS_METADATA_MOVE);
            }
            metadataRemoved = true;

            var blocker = cleanupBlocker(templateId, journal);
            if (blocker != null) return entry(deletion, Disposition.RETAINED, true, blocker);
            for (long revision : deletion.artifactRevisions()) {
                invalidated.add(new Artifact(templateId, revision));
                templateStore.delete(templateId, revision);
                templateStore.matchVariants().delete(templateId, revision);
                acousticArtifacts.delete(templateId, revision);
                acousticArtifacts.navigationArtifacts().delete(templateId, revision);
            }
            if (quarantine != null) maps.removeDeletionQuarantine(mapId, quarantine);
            deletionTransactions.delete(mapId);
            return entry(deletion, Disposition.COMPLETED, true, null);
        } catch (IOException | RuntimeException failure) {
            Veiled.LOGGER.warn("Could not reconcile map deletion {}", mapId, failure);
            return entry(deletion, Disposition.RETAINED, metadataRemoved, Blocker.IO_FAILURE);
        }
    }

    private Entry reconcileMissing(Entry attempt) {
        try {
            if (maps.checkedDeletionMetadataExists(attempt.mapId()) && (attempt.quarantineId() == null
                    || !maps.checkedDeletionQuarantineExists(attempt.mapId(), attempt.quarantineId()))) {
                deletionTransactions.delete(attempt.mapId());
                return new Entry(attempt.mapId(), attempt.templateId(), attempt.quarantineId(),
                    Disposition.CANCELLED_BEFORE_METADATA_MOVE, false, null);
            }
        } catch (IOException | RuntimeException failure) {
            Veiled.LOGGER.warn("Could not verify deletion journal for {}", attempt.mapId(), failure);
        }
        return attempt;
    }

    private Blocker cleanupBlocker(String templateId, MapDeletionTransactionStore.LoadReport journal) {
        if (!journal.problems().isEmpty()) return Blocker.UNREADABLE_JOURNAL;
        if (!maps.loadProblems().isEmpty()) return Blocker.MAP_METADATA;
        if (pins.references(templateId)) return Blocker.ARTIFACT_PIN;
        var templateBlocker = maps.templateDeletionBlocker(templateId, null);
        if (templateBlocker != null) return templateBlocker;

        var saves = saveTransactions.loadIdentities();
        if (!saves.problems().isEmpty() || saves.transactions().stream().anyMatch(save -> save.templateId().equals(templateId))) {
            return Blocker.SAVE_TRANSACTION;
        }
        return null;
    }

    private static Entry entry(MapDeletionTransaction deletion, Disposition disposition, boolean metadataRemoved, Blocker blocker) {
        return new Entry(deletion.mapId(), deletion.templateId(), deletion.quarantineId(), disposition, metadataRemoved, blocker);
    }
}
