package net.methanium.veiled.map;

import net.methanium.veiled.world.WorldTemplateStore;

public final class MapSaveRecovery {
    private final MapRepository maps;
    private final WorldTemplateStore templates;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.acoustic.AcousticArtifactStore acoustics;
    private final net.methanium.veiled.world.SpatialArtifactPins pins;
    private final java.util.Set<String> recovered = new java.util.LinkedHashSet<>();
    private final java.util.Set<String> abandoned = new java.util.LinkedHashSet<>();
    private final java.util.Map<String, String> blocked = new java.util.LinkedHashMap<>();
    private boolean transactionJournalReadable = true;

    public RecoveryReport report() { return new RecoveryReport(recovered, abandoned, blocked); }

    public boolean blocksMap(String mapId) {
        return blocked.containsKey(mapId) || blocked.containsKey("<transaction-journal>");
    }

    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.acoustic.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions) {
        this(maps, templates, acoustics, transactions, new net.methanium.veiled.world.SpatialArtifactPins());
    }
    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.acoustic.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions,
            net.methanium.veiled.world.SpatialArtifactPins pins) {
        this.maps = maps;
        this.templates = templates;
        this.acoustics = java.util.Objects.requireNonNull(acoustics);
        this.transactions = transactions;
        this.pins = pins;
    }

    public RecoveryReport recover() {
        recover(null);
        if (transactionJournalReadable) {
            templates.cleanupOrphanedStaging();
            templates.matchVariants().cleanupOrphanedStaging();
        }
        return report();
    }

    public void recover(String mapId) {
        MapSaveTransactionStore.LoadReport loaded;
        try { loaded = transactions.loadReport(); }
        catch (RuntimeException failure) {
            transactionJournalReadable = false;
            blocked.put("<transaction-journal>", "Cannot read save transaction directory: " + failure.getMessage());
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map save recovery is blocked. Save transactions and artifacts were retained", failure);
            return;
        }
        transactionJournalReadable = loaded.problems().isEmpty();
        for (var problem : loaded.problems()) {
            String key = problem.mapId() == null ? "<transaction-journal>" : problem.mapId();
            blocked.put(key, "Unreadable save transaction " + problem.path() + ": " + problem.reason());
        }
        for (MapSaveTransaction transaction : loaded.transactions()) {
            if (mapId != null && !transaction.mapId().equals(mapId)) continue;
            try {
                recoverTransaction(transaction);
            } catch (RuntimeException failure) {
                blocked.put(transaction.mapId(), "Recovery blocked: " + failure.getMessage());
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Map save recovery is blocked for {}. Its transaction and artifacts were retained",
                    transaction.mapId(), failure);
            }
        }
    }

    private void recoverTransaction(MapSaveTransaction transaction) {
        final MapSaveTransaction original = transaction;
        boolean committed;
        try {
            var identities = maps.persistedIdentities(transaction.mapId());
            boolean conflictingIdentity = identities.stream().anyMatch(identity ->
                identity.revision() == original.targetRevision()
                    && !original.templateId().equals(identity.templateId()));
            if (conflictingIdentity) throw new IllegalStateException("Persisted metadata conflicts with save transaction");
            committed = identities.stream().anyMatch(identity ->
                original.templateId().equals(identity.templateId())
                    && original.targetRevision() == identity.revision()
                    && original.targetDefinition().artifactRevision() == identity.artifactRevision());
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
                if (pins.pinned(transaction.templateId(), artifactRevision)) throw new IllegalStateException("Unresolved publication artifacts are retained by a lobby release");
                if (transaction.recoveryId() == null) {
                    transaction = transaction.withRecoveryId(java.util.UUID.randomUUID().toString());
                    transactions.write(transaction);
                }
                transactions.retainAbandoned(transaction);
                templates.quarantine(transaction.templateId(), artifactRevision,
                    templates.recoveryDirectory(transaction.recoveryId()).resolve("template"));
                templates.matchVariants().quarantine(transaction.templateId(), artifactRevision,
                    templates.matchVariants().recoveryDirectory(transaction.recoveryId()).resolve("match-template"));
                acoustics.quarantine(transaction.templateId(), artifactRevision,
                    acoustics.recoveryDirectory(transaction.recoveryId()).resolve("acoustics.bin"));
                acoustics.navigationArtifacts().quarantine(transaction.templateId(), artifactRevision,
                    acoustics.navigationArtifacts().recoveryDirectory(transaction.recoveryId()).resolve("navigation.bin"));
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
                    if (topology.requiresMatchTemplate()
                            && !templates.matchVariants().validate(transaction.templateId(), artifactRevision, true).valid())
                        throw new IllegalStateException("Missing or invalid committed match template");
                } catch (RuntimeException failure) {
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
