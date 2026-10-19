package net.methanium.veiled.map;

import net.methanium.veiled.world.WorldTemplateStore;

public final class MapSaveRecovery {
    private final MapRepository maps;
    private final WorldTemplateStore templates;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acoustics;

    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.acoustic.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions) {
        this.maps = maps;
        this.templates = templates;
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = transactions;
    }

    public void recover() {
        recover(null);
        templates.cleanupOrphanedStaging();
    }

    public void recover(String mapId) {
        for (MapSaveTransaction transaction : transactions.loadAll()) {
            if (mapId != null && !transaction.mapId().equals(mapId)) continue;
            MapDefinition current = maps.get(transaction.mapId());
            if (current == null) current = maps.getLegacy(transaction.mapId());
            boolean committed = transaction.targetDefinition().equals(current)
                || transaction.targetDefinition().equals(maps.getDraft(transaction.mapId()));
            boolean templateExists = templates.exists(transaction.templateId(), transaction.targetRevision());

            if (committed && !templateExists) {
                throw new IllegalStateException("Map '" + transaction.mapId()
                    + "' references committed template revision " + transaction.targetRevision()
                    + " but that template is unavailable");
            }
            if (!committed) {
                templates.delete(transaction.templateId(), transaction.targetRevision());
                acoustics.delete(transaction.templateId(), transaction.targetRevision());
            } else if (transaction.kind() == MapSaveTransaction.SaveKind.PUBLISHED
                    && !acoustics.exists(transaction.templateId(), transaction.targetRevision())) {
                throw new IllegalStateException("Committed map " + transaction.mapId()
                    + " is missing compiled acoustics " + transaction.targetRevision());
            }
            transactions.delete(transaction.mapId());
        }
    }
}
