package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.MapDefinition;

import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;

public final class MapSaveRecovery {
    private final MapRepository maps;
    private final WorldTemplateStore templates;
    private final MapSaveTransactionStore transactions;
    private final net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics;
    private final net.methanium.veiled.infrastructure.world.SpatialArtifactPins pins;
    private final java.util.Set<String> recovered = new java.util.LinkedHashSet<>();
    private final java.util.Set<String> abandoned = new java.util.LinkedHashSet<>();
    private static final String JOURNAL = "<transaction-journal>";
    private java.util.Map<String, String> journalProblems = java.util.Map.of();
    private String directoryFailure;
    private final java.util.Map<String, String> transactionBlocks = new java.util.LinkedHashMap<>();
    private boolean transactionJournalReadable = true;
    private record VerifiedMetadata(net.methanium.veiled.map.model.MapDefinition requested,
            MapRepository.PersistedDefinition receipt, boolean notCommitted) {}
    private final java.util.Map<String, VerifiedMetadata> verifiedMetadata = new java.util.LinkedHashMap<>();

    public net.methanium.veiled.map.publication.PublicationRecoveryEvidence evidence(
            net.methanium.veiled.map.model.MapDefinition requested) {
        var verified = verifiedMetadata.get(requested.id());
        if (verified == null || !verified.requested().equals(requested))
            return net.methanium.veiled.map.publication.PublicationRecoveryEvidence.UNKNOWN;
        if (verified.receipt() == null && !verified.notCommitted())
            return net.methanium.veiled.map.publication.PublicationRecoveryEvidence.UNKNOWN;
        return new net.methanium.veiled.map.publication.PublicationRecoveryEvidence(verified.receipt(),
            verified.notCommitted(), !blocksMap(requested.id()));
    }

    public RecoveryReport report() { return new RecoveryReport(recovered, abandoned, currentBlockers()); }

    public boolean blocksMap(String mapId) {
        return problemForMap(mapId) != null;
    }

    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions) {
        this(maps, templates, acoustics, transactions, new net.methanium.veiled.infrastructure.world.SpatialArtifactPins());
    }
    public MapSaveRecovery(MapRepository maps, WorldTemplateStore templates,
            net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore acoustics, MapSaveTransactionStore transactions,
            net.methanium.veiled.infrastructure.world.SpatialArtifactPins pins) {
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
            directoryFailure = "Cannot read save transaction directory: " + failure.getMessage();
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map save recovery is blocked. Save transactions and artifacts were retained", failure);
            return;
        }
        acceptCompleteScan(loaded);
        for (MapSaveTransaction transaction : loaded.transactions()) {
            if (mapId != null && !transaction.mapId().equals(mapId)) continue;
            try {
                recoverTransaction(transaction);
            } catch (RuntimeException failure) {
                transactionBlocks.put(transaction.mapId(), "Recovery blocked: " + failure.getMessage());
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Map save recovery is blocked for {}. Its transaction and artifacts were retained",
                    transaction.mapId(), failure);
            }
        }
    }

    public record DetachedResult(MapSaveRecovery diagnostics, MapStore.LoadedMaps metadata, String mapId) {}
    public java.util.concurrent.Callable<DetachedResult> detached(String mapId) {
        var scan = journalProblems; var directory = directoryFailure;
        var blocks = java.util.Map.copyOf(transactionBlocks);
        var previousRecovered = java.util.Set.copyOf(recovered); var previousAbandoned = java.util.Set.copyOf(abandoned);
        var previousEvidence = java.util.Map.copyOf(verifiedMetadata);
        return () -> {
            var detachedMaps = maps.detachedCopy();
            var worker = new MapSaveRecovery(detachedMaps, templates, acoustics, transactions, pins);
            worker.journalProblems = scan; worker.directoryFailure = directory;
            worker.transactionBlocks.putAll(blocks); worker.recovered.addAll(previousRecovered); worker.abandoned.addAll(previousAbandoned);
            worker.verifiedMetadata.putAll(previousEvidence);
            if (mapId == null) worker.recover(); else worker.recover(mapId);
            return new DetachedResult(worker, detachedMaps.loadDetached(), mapId);
        };
    }
    public void install(DetachedResult result) {
        var diagnostics = result.diagnostics();
        journalProblems = diagnostics.journalProblems; directoryFailure = diagnostics.directoryFailure;
        if (result.mapId() == null) {
            verifiedMetadata.clear(); verifiedMetadata.putAll(diagnostics.verifiedMetadata);
            transactionBlocks.clear(); transactionBlocks.putAll(diagnostics.transactionBlocks);
            maps.installLoaded(result.metadata());
        } else {
            var id = result.mapId();
            verifiedMetadata.remove(id);
            if (diagnostics.verifiedMetadata.containsKey(id)) verifiedMetadata.put(id, diagnostics.verifiedMetadata.get(id));
            transactionBlocks.remove(id);
            if (diagnostics.transactionBlocks.containsKey(id)) transactionBlocks.put(id, diagnostics.transactionBlocks.get(id));
            diagnostics.transactionBlocks.forEach((key, reason) -> { if (!key.equals(id) && !recovered.contains(key)) transactionBlocks.putIfAbsent(key, reason); });
            maps.installScoped(result.metadata(), id);
        }
        recovered.addAll(diagnostics.recovered); abandoned.addAll(diagnostics.abandoned);
        transactionJournalReadable = diagnostics.transactionJournalReadable;
    }


    private void acceptCompleteScan(MapSaveTransactionStore.LoadReport loaded) {
        var nextProblems = new java.util.LinkedHashMap<String, String>();
        for (var problem : loaded.problems()) {
            String key = problem.mapId() == null ? JOURNAL : problem.mapId();
            nextProblems.merge(key, "Unreadable save transaction " + problem.path() + ": " + problem.reason(),
                (left, right) -> left + "\n" + right);
        }
        journalProblems = java.util.Map.copyOf(nextProblems);
        directoryFailure = null;
        transactionJournalReadable = loaded.problems().isEmpty();
        for (var transaction : loaded.transactions()) {
            transactionBlocks.putIfAbsent(transaction.mapId(), "Save transaction awaits recovery");
        }
    }

    private java.util.Map<String, String> currentBlockers() {
        var result = new java.util.LinkedHashMap<>(transactionBlocks);
        journalProblems.forEach((key, reason) -> result.merge(key, reason, (left, right) -> left + "\n" + right));
        if (directoryFailure != null) result.merge(JOURNAL, directoryFailure, (left, right) -> left + "\n" + right);
        return result;
    }

    public String problemForMap(String mapId) {
        var problems = currentBlockers();
        String global = problems.get(JOURNAL);
        String local = problems.get(mapId);
        if (global == null) return local;
        return local == null ? global : global + "\n" + local;
    }

    private void validateNavigation(MapDefinition definition) {
        String template = definition.worldTemplateId();
        long revision = definition.artifactRevision();
        try {
            acoustics.navigationArtifacts().validate(template, revision,
                net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput.from(definition), () -> {});
        } catch (java.io.IOException failure) {
            throw new IllegalStateException("Could not verify navigation " + template + "@" + revision, failure);
        }
    }

    private void recoverTransaction(MapSaveTransaction transaction) {
        final MapSaveTransaction original = transaction;
        verifiedMetadata.remove(transaction.mapId());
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
            MapRepository.PersistedDefinition receipt = null;
            if (committed) {
                try {
                    var persisted = maps.persistedDefinitions(transaction.mapId()).stream()
                        .filter(definition -> definition.equals(original.targetDefinition())).findFirst();
                    if (persisted.isPresent()) receipt = new MapRepository.PersistedDefinition(persisted.get(),
                        transaction.kind() == MapSaveTransaction.SaveKind.DRAFT);
                } catch (RuntimeException unavailable) {
                    // Invalid gameplay settings do not undo a verified committed artifact identity.
                    net.methanium.veiled.Veiled.LOGGER.debug("Committed metadata receipt is unavailable for {}", transaction.mapId(), unavailable);
                }
            }
            verifiedMetadata.put(transaction.mapId(), new VerifiedMetadata(original.targetDefinition(), receipt, !committed));
        } catch (RuntimeException failure) {
            transactionBlocks.put(transaction.mapId(), "Cannot establish committed metadata: " + failure.getMessage());
            throw failure;
        }
        long artifactRevision = transaction.targetDefinition().artifactRevision();
        boolean sharedArtifacts = artifactRevision != transaction.targetRevision();
        boolean templateExists = templates.exists(transaction.templateId(), artifactRevision);

        if (transaction.publicationId() != null && transaction.requirements().acousticRequired() && !sharedArtifacts) {
            try {
                acoustics.discardStaging(transaction.acousticBinding());
            } catch (java.io.IOException failure) {
                throw new IllegalStateException("Could not remove transaction acoustic staging", failure);
            }
        }

        if (committed && !templateExists) {
            transactionBlocks.put(transaction.mapId(), "Missing committed template " + transaction.templateId() + "@" + artifactRevision);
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
            transactionBlocks.put(transaction.mapId(), "Missing compiled acoustics for revision " + artifactRevision);
            throw new IllegalStateException("Committed map " + transaction.mapId()
                + " is missing compiled acoustics " + artifactRevision);
        }
        if (committed) {
            if (transaction.requirements().navigationRequired()) {
                validateNavigation(transaction.targetDefinition());
            }
            if (transaction.requirements().matchTemplateRequired()) {
                var match = templates.matchVariants().validate(transaction.templateId(), artifactRevision, true);
                if (!match.valid()) throw new IllegalStateException("Missing or invalid committed match template: " + match.reason());
            }
            var validation = templates.validate(transaction.templateId(), artifactRevision);
            if (!validation.valid()) {
                transactionBlocks.put(transaction.mapId(), validation.reason());
                throw new IllegalStateException("Committed map " + transaction.mapId() + ": " + validation.reason());
            }
            if (transaction.kind() == MapSaveTransaction.SaveKind.PUBLISHED) {
                try {
                    boolean requiresNavigation;
                    boolean requiresMatchTemplate;
                    if (transaction.publicationId() == null) {
                        try (var topology = acoustics.load(transaction.templateId(), artifactRevision)) {
                            requiresNavigation = topology.requiresNavigation();
                            requiresMatchTemplate = topology.requiresMatchTemplate();
                        }
                    } else {
                        var binding = transaction.acousticBinding();
                        var recorded = java.util.Objects.requireNonNull(transaction.acousticReceipt(), "Missing committed acoustic receipt");
                        recorded.requireBinding(binding);
                        var verified = acoustics.validate(binding, new net.methanium.veiled.infrastructure.world.storage.IoCancellation());
                        if (!recorded.equals(verified)) throw new IllegalStateException("Committed acoustic bytes differ from the validation receipt");
                        requiresNavigation = verified.requiresNavigation();
                        requiresMatchTemplate = verified.requiresMatchTemplate();
                    }
                    if (!transaction.requirements().navigationRequired()
                            && (requiresNavigation || transaction.targetDefinition().paths().hasAuthoredIntent())) validateNavigation(transaction.targetDefinition());
                    if (requiresMatchTemplate
                            && !templates.matchVariants().validate(transaction.templateId(), artifactRevision, true).valid())
                        throw new IllegalStateException("Missing or invalid committed match template");
                } catch (java.io.IOException failure) {
                    throw new IllegalStateException("Could not verify committed acoustic bytes", failure);
                } catch (RuntimeException failure) {
                    transactionBlocks.put(transaction.mapId(), "Revision " + transaction.targetRevision() + ": " + failure.getMessage());
                    throw failure;
                }
            }
        }
        transactions.delete(transaction.mapId());
        recovered.add(transaction.mapId());
        transactionBlocks.remove(transaction.mapId());
    }
}
