package net.methanium.veiled.map.persistence;

import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.file.Files;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.PublicationRecoveryEvidence;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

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
    private record VerifiedMetadata(MapDefinition metadata, String cartographyHash, WeakReference<MapDefinition> admitted,
            boolean adoptable, boolean notCommitted, boolean draft) {
        boolean matches(MapDefinition request) {
            if (admitted.get() == request) return true;
            if (!metadata.equals(request.withCartography(null))) return false;
            return request.hasCartography() ? cartographyHash != null
                && cartographyHash.equals(CartographyArchive.contentHash(request.cartography())) : cartographyHash == null;
        }

        VerifiedMetadata bind(MapDefinition request) throws IOException {
            if (matches(request) || cartographyHash == null || !request.hasCartography()
                    || !metadata.equals(request.withCartography(null))) return this;
            return cartographyHash.equals(encodeCartographyHash(request.cartography()))
                ? new VerifiedMetadata(metadata, cartographyHash, new WeakReference<>(request), adoptable, notCommitted, draft) : this;
        }
    }

    private final java.util.Map<String, VerifiedMetadata> verifiedMetadata = new java.util.LinkedHashMap<>();

    public PublicationRecoveryEvidence evidence(MapDefinition requested) {
        var verified = verifiedMetadata.get(requested.id());
        if (verified == null || !verified.matches(requested) || !verified.adoptable() && !verified.notCommitted())
            return PublicationRecoveryEvidence.UNKNOWN;
        var receipt = verified.adoptable() ? new MapRepository.PersistedDefinition(requested, verified.draft()) : null;
        return new PublicationRecoveryEvidence(receipt, verified.notCommitted(), !blocksMap(requested.id()));
    }

    private static String cartographyHash(CartographyDefinition book) throws IOException {
        if (book == null) return null;
        var hash = CartographyArchive.contentHash(book);
        return hash != null ? hash : encodeCartographyHash(book);
    }

    private static String encodeCartographyHash(CartographyDefinition book) throws IOException {
        var temporary = Files.createTempFile("veiled-recovery-cartography-", ".bin");
        try {
            CartographyArchive.write(temporary, book);
            return PackageHashes.sha256(temporary);
        } finally {
            Files.deleteIfExists(temporary);
        }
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
        recover(mapId, null);
    }

    private void recover(String mapId, MapDefinition requested) {
        MapSaveTransactionStore.LoadReport loaded;
        try { loaded = transactions.loadReport(mapId); }
        catch (RuntimeException failure) {
            transactionJournalReadable = false;
            directoryFailure = "Cannot read save transaction directory: " + failure.getMessage();
            net.methanium.veiled.Veiled.LOGGER.error(
                "Map save recovery is blocked. Save transactions and artifacts were retained", failure);
            return;
        }
        try (loaded) {
            acceptCompleteScan(loaded);
            if (mapId == null && transactionJournalReadable) {
                var stages = loaded.transactions().stream().map(MapSaveTransaction::nativeCheckpoint)
                    .filter(java.util.Objects::nonNull).map(MapSaveTransaction.NativeCheckpoint::stagingDirectory)
                    .collect(java.util.stream.Collectors.toUnmodifiableSet());
                maps.reconcileOrphanedDraftCheckpoints(stages);
                transactions.removeOrphanedArchives();
            }
            boolean found = false;
            for (MapSaveTransaction transaction : loaded.transactions()) {
                if (mapId != null && !transaction.mapId().equals(mapId)) continue;
                found = true;
                try {
                    recoverTransaction(transaction, requested);
                } catch (RuntimeException failure) {
                    transactionBlocks.put(transaction.mapId(), "Recovery blocked: " + failure.getMessage());
                    net.methanium.veiled.Veiled.LOGGER.error(
                        "Map save recovery is blocked for {}. Its transaction and artifacts were retained",
                        transaction.mapId(), failure);
                }
            }
            if (!found && requested != null && !blocksMap(mapId)) {
                var proof = verifiedMetadata.get(mapId);
                if (proof != null) {
                    try {
                        verifiedMetadata.put(mapId, proof.bind(requested));
                    } catch (IOException | RuntimeException failure) {
                        net.methanium.veiled.Veiled.LOGGER.warn("Could not verify recovered cartography for {}", mapId, failure);
                    }
                }
            }
        }
    }

    public record DetachedResult(MapSaveRecovery diagnostics, MapStore.LoadedMaps metadata, String mapId) {}
    public java.util.concurrent.Callable<DetachedResult> detached(String mapId, MapDefinition requested) {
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
            if (mapId == null) worker.recover(); else worker.recover(mapId, requested);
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

    private void recoverTransaction(MapSaveTransaction transaction, MapDefinition requested) {
        final MapSaveTransaction original = transaction;
        verifiedMetadata.remove(transaction.mapId());
        boolean committed;
        try {
            var checkpoint = original.nativeCheckpoint();
            if (checkpoint != null) {
                committed = maps.draftCheckpointCommitted(transaction.mapId(), checkpoint);
            } else {
                var identities = maps.persistedIdentities(transaction.mapId());
                boolean conflictingIdentity = identities.stream().anyMatch(identity ->
                    identity.revision() == original.targetRevision() && !original.templateId().equals(identity.templateId()));
                if (conflictingIdentity) throw new IllegalStateException("Persisted metadata conflicts with save transaction");
                committed = identities.stream().anyMatch(identity ->
                    original.templateId().equals(identity.templateId())
                        && original.targetRevision() == identity.revision()
                        && original.targetDefinition().artifactRevision() == identity.artifactRevision());
            }
            maps.reload();
            boolean adoptable = false;
            if (committed && checkpoint != null) {
                maps.verifyCheckpointDraft(original.targetDefinition());
                adoptable = true;
            } else if (committed) {
                try {
                    adoptable = maps.matchesPersistedDefinition(original.targetDefinition());
                } catch (RuntimeException unavailable) {
                    // Invalid gameplay settings do not undo a verified committed artifact identity.
                    net.methanium.veiled.Veiled.LOGGER.debug("Committed metadata receipt is unavailable for {}", transaction.mapId(), unavailable);
                }
            }

            var target = original.targetDefinition();
            var admitted = requested != null && target.equals(requested) ? requested : null;
            verifiedMetadata.put(transaction.mapId(), new VerifiedMetadata(target.withCartography(null), cartographyHash(target.cartography()),
                new WeakReference<>(admitted), adoptable, !committed, transaction.kind() == MapSaveTransaction.SaveKind.DRAFT));
        } catch (IOException | RuntimeException failure) {
            throw new IllegalStateException("Cannot establish committed metadata: " + failure.getMessage(), failure);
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
