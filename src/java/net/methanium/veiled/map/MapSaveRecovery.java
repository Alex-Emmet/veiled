package net.methanium.veiled.map;

import net.methanium.veiled.world.WorldTemplateStore;

public final class MapSaveRecovery {
    private final MapRepository maps;
    private final WorldTemplateStore templates;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acoustics;
    private final java.util.Set<String> recovered = new java.util.LinkedHashSet<>();
    private final java.util.Set<String> abandoned = new java.util.LinkedHashSet<>();
    private final java.util.Map<String, String> blocked = new java.util.LinkedHashMap<>();

    public RecoveryReport report() { return new RecoveryReport(recovered, abandoned, blocked); }

    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.acoustic.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions) {
        this.maps = maps;
        this.templates = templates;
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = transactions;
    }

    public RecoveryReport recover() {
        recover(null);
        templates.cleanupOrphanedStaging();
        templates.matchVariants().cleanupOrphanedStaging();
        return report();
    }

    public void recover(String mapId) {
        for (MapSaveTransaction transaction : transactions.loadAll()) {
            if (mapId != null && !transaction.mapId().equals(mapId)) continue;
            boolean committed;
            try {
                committed = maps.persistedDefinitions(transaction.mapId()).stream().anyMatch(definition ->
                    transaction.templateId().equals(definition.worldTemplateId()) && transaction.targetRevision() == definition.revision());
                maps.reload();
            } catch (RuntimeException failure) {
                blocked.put(transaction.mapId(), "Cannot establish committed metadata: " + failure.getMessage());
                throw failure;
            }
            long artifactRevision = transaction.targetDefinition().artifactRevision();
            boolean sharedArtifacts = artifactRevision != transaction.targetRevision();
            boolean templateExists = templates.exists(transaction.templateId(), artifactRevision);

            if (committed && !templateExists) {
                blocked.put(transaction.mapId(), "Missing committed template " + transaction.templateId() + "@" + artifactRevision);
                throw new IllegalStateException("Map '" + transaction.mapId()
                    + "' references committed template revision " + artifactRevision
                    + " but that template is unavailable");
            }
            if (!committed) {
                if (!sharedArtifacts) {
                    templates.delete(transaction.templateId(), artifactRevision);
                    templates.matchVariants().delete(transaction.templateId(), artifactRevision);
                    acoustics.delete(transaction.templateId(), artifactRevision);
                    acoustics.navigationArtifacts().delete(transaction.templateId(), artifactRevision);
                }
                abandoned.add(transaction.templateId() + "@" + transaction.targetRevision());
            } else if (transaction.kind() == MapSaveTransaction.SaveKind.PUBLISHED
                    && !acoustics.exists(transaction.templateId(), artifactRevision)) {
                blocked.put(transaction.mapId(), "Missing compiled acoustics for revision " + artifactRevision);
                throw new IllegalStateException("Committed map " + transaction.mapId()
                    + " is missing compiled acoustics " + artifactRevision);
            }
            if (committed) {
                if (transaction.requirements().navigationRequired()) {
                    acoustics.navigationArtifacts().load(transaction.templateId(), artifactRevision);
                }
                if (transaction.requirements().matchTemplateRequired()) {
                    var match = templates.matchVariants().validate(transaction.templateId(), artifactRevision, true);
                    if (!match.valid()) throw new IllegalStateException("Missing or invalid committed match template: " + match.reason());
                }
                var validation = templates.validate(transaction.templateId(), artifactRevision);
                if (!validation.valid()) {
                    blocked.put(transaction.mapId(), validation.reason());
                    throw new IllegalStateException("Committed map " + transaction.mapId() + ": " + validation.reason());
                }
                if (transaction.kind() == MapSaveTransaction.SaveKind.PUBLISHED) {
                    try {
                        var topology = acoustics.load(transaction.templateId(), artifactRevision);
                        if (topology.requiresNavigation()) acoustics.navigationArtifacts().load(transaction.templateId(), artifactRevision);
                        if (topology.requiresMatchTemplate() && !templates.matchVariants().validate(transaction.templateId(), artifactRevision, true).valid())
                            throw new IllegalStateException("Missing or invalid committed match template");
                    }
                    catch (RuntimeException failure) {
                        blocked.put(transaction.mapId(), "Revision " + transaction.targetRevision() + ": " + failure.getMessage());
                        throw failure;
                    }
                }
            }
            transactions.delete(transaction.mapId());
            recovered.add(transaction.mapId());
            blocked.remove(transaction.mapId());
        }
    }
}
