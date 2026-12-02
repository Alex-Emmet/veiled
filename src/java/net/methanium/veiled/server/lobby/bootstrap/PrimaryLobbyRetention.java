package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.bootstrap.LobbyQuarantineInventory.Entry;
import net.methanium.veiled.server.lobby.bootstrap.LobbyQuarantineInventory.Seal;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Phase;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyTransactionRecord.CleanupState;

final class PrimaryLobbyRetention {
    private static final List<String> PAYLOADS = List.of("backup", "discarded", "staging", "move-probe");

    record CleanupIntent(UUID owner, UUID installation, boolean deleting, List<Entry> entries, Seal seal) {
        CleanupIntent {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(installation);
            if ((entries == null) == (seal == null)) throw new IllegalArgumentException("Missing or ambiguous cleanup inventory");
            if (entries != null) {
                entries = List.copyOf(entries);
                if (entries.stream().anyMatch(entry -> !PAYLOADS.contains(entry.path().split("/", 2)[0]))
                        || entries.stream().map(Entry::path).distinct().count() != entries.size()) {
                    throw new IllegalArgumentException("Invalid legacy cleanup inventory paths");
                }
            }
        }
    }

    private final Path root;
    private final PrimaryLobbyJournalStore store;
    private final RetainedLobbyBundleStore bundles;
    private final PrimaryLobbyInstaller.Checkpoint checkpoint;

    PrimaryLobbyRetention(Path root, PrimaryLobbyJournalStore store, RetainedLobbyBundleStore bundles,
            PrimaryLobbyInstaller.Checkpoint checkpoint) {
        this.root = root;
        this.store = store;
        this.bundles = bundles;
        this.checkpoint = checkpoint;
    }

    void reclaim(PrimaryLobbyOwnership owner, PrimaryLobbyReceipt stable, IoCancellation cancellation) throws IOException {
        var index = store.index(owner);
        var installed = store.installed();
        var ids = index.knownInstallationIds();
        int stablePosition = ids.indexOf(stable.installationId());
        if (stablePosition < 0) throw invalid("Stable receipt has no indexed transaction");
        for (int position = 0; position <= stablePosition; position++) {
            cancellation.check();
            var id = ids.get(position);
            if (id.equals(index.activeInstallationId())) continue;
            var record = store.transaction(owner, id);
            if (!record.progress().terminal()) throw invalid("Cannot reclaim nonterminal primary lobby transaction " + id);
            if (record.cleanupState() != CleanupState.CLEANUP_COMPLETE) {
                record = clean(record, cancellation);
            } else {
                retireInventory(record, cancellation);
            }
            if (record.cleanupState() == CleanupState.CLEANUP_COMPLETE && position < stablePosition
                    && (installed == null || !id.equals(installed.installationId()))) {
                store.archive(owner, record);
            }
        }
    }

    void reclaimInterrupted(PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        var index = store.index(owner);
        for (var id : index.knownInstallationIds()) {
            cancellation.check();
            if (id.equals(index.activeInstallationId())) continue;
            var record = store.transaction(owner, id);
            if (record.progress().phase() == Phase.ROLLED_BACK) {
                var cleaned = record.cleanupState() == CleanupState.CLEANUP_COMPLETE ? record : clean(record, cancellation);
                if (cleaned.cleanupState() == CleanupState.CLEANUP_COMPLETE) {
                    retireInventory(cleaned, cancellation);
                    store.archive(owner, cleaned);
                }
            }
        }
    }

    private PrimaryLobbyTransactionRecord clean(PrimaryLobbyTransactionRecord record, IoCancellation cancellation)
            throws IOException {
        var journal = record.progress();
        Path transaction = store.transactionPath(journal.id()).getParent();
        Path quarantine = transaction.resolve("quarantine");
        Path intentPath = transaction.resolve("cleanup.json");
        Path inventory = transaction.resolve(LobbyQuarantineInventory.FILE);
        CleanupIntent intent = PrimaryLobbyFiles.exists(intentPath) ? readIntent(record, intentPath) : null;
        if (record.cleanupState() == CleanupState.RETAINED) {
            checkpoint.reached("cleanup-stable-backup");
            boolean partial = journal.phase() == Phase.ROLLED_BACK && journal.directories().stream()
                .anyMatch(directory -> directory.candidateDigest() == null) && PrimaryLobbyFiles.exists(transaction.resolve("staging"));
            if (partial && !verifyInterruptedCopy(record, transaction, cancellation)) return record;

            verifyPayloadRoots(transaction, journal, partial, cancellation);
            if (intent == null) {
                var trees = PAYLOADS.stream().map(transaction::resolve).toList();
                var seal = LobbyQuarantineInventory.capture(inventory, transaction, trees, cancellation);
                intent = new CleanupIntent(record.saveOwnerId(), journal.id(), false, null, seal);
                PrimaryLobbyJournalStore.write(intentPath, CleanupIntent.class, intent);
            } else if (intent.deleting()) {
                throw invalid("Primary lobby cleanup started before recording its intent " + transaction);
            }
        } else if (intent == null) {
            throw invalid("Missing primary lobby cleanup intent " + transaction);
        }

        if (intent.entries() != null) {
            var seal = LobbyQuarantineInventory.migrate(inventory, intent.entries(), cancellation);
            intent = new CleanupIntent(intent.owner(), intent.installation(), intent.deleting(), null, seal);
            PrimaryLobbyJournalStore.write(intentPath, CleanupIntent.class, intent);
        }
        if (record.cleanupState() == CleanupState.RETAINED) {
            var updated = record.update(journal, CleanupState.CLEANUP_INTENT);
            store.replace(record, updated);
            record = updated;
        }

        PrimaryLobbyFiles.mkdir(quarantine);
        if (!intent.deleting()) {
            for (String payload : PAYLOADS) {
                Path source = transaction.resolve(payload);
                Path target = quarantine.resolve(payload);
                if (PrimaryLobbyFiles.exists(source)) {
                    if (PrimaryLobbyFiles.exists(target)) throw invalid("Duplicate primary lobby quarantine payload " + target);
                    LobbyQuarantineInventory.verify(inventory, intent.seal(), transaction, payload, true, cancellation);
                    PrimaryLobbyFiles.move(source, target);
                    checkpoint.reached("after-quarantine-" + payload);
                }
            }

            verifyDeleting(transaction, quarantine, inventory, intent, true, cancellation);
            intent = new CleanupIntent(intent.owner(), intent.installation(), true, null, intent.seal());
            PrimaryLobbyJournalStore.write(intentPath, CleanupIntent.class, intent);
        } else {
            verifyDeleting(transaction, quarantine, inventory, intent, false, cancellation);
        }

        LobbyQuarantineInventory.deleteVerifiedTree(quarantine, cancellation, checkpoint, "after-cleanup-delete");
        var finished = record.update(journal, CleanupState.CLEANUP_COMPLETE);
        store.replace(record, finished);
        LobbyQuarantineInventory.retire(inventory);
        return finished;
    }

    private static CleanupIntent readIntent(PrimaryLobbyTransactionRecord record, Path path) throws IOException {
        var intent = PrimaryLobbyJournalStore.read(path, CleanupIntent.class);
        if (!record.saveOwnerId().equals(intent.owner()) || !record.progress().id().equals(intent.installation())) {
            throw invalid("Foreign primary lobby cleanup intent " + path);
        }
        return intent;
    }

    private void retireInventory(PrimaryLobbyTransactionRecord record, IoCancellation cancellation) throws IOException {
        Path transaction = store.transactionPath(record.progress().id()).getParent();
        Path inventory = transaction.resolve(LobbyQuarantineInventory.FILE);
        if (!PrimaryLobbyFiles.exists(inventory)) return;

        var intent = readIntent(record, transaction.resolve("cleanup.json"));
        Path quarantine = transaction.resolve("quarantine");
        if (!intent.deleting() || intent.seal() == null || PrimaryLobbyFiles.exists(quarantine)) {
            throw invalid("Unclassified primary lobby quarantine inventory " + inventory);
        }
        LobbyQuarantineInventory.verify(inventory, intent.seal(), quarantine, null, false, cancellation);
        LobbyQuarantineInventory.retire(inventory);
    }

    private static void verifyDeleting(Path transaction, Path quarantine, Path inventory, CleanupIntent intent,
            boolean complete, IoCancellation cancellation) throws IOException {
        for (String payload : PAYLOADS) {
            if (PrimaryLobbyFiles.exists(transaction.resolve(payload))) {
                throw invalid("Primary lobby payload reappeared before cleanup " + transaction.resolve(payload));
            }
        }
        LobbyQuarantineInventory.verify(inventory, intent.seal(), quarantine, null, complete, cancellation);
    }

    private boolean verifyInterruptedCopy(PrimaryLobbyTransactionRecord record, Path transaction, IoCancellation cancellation)
            throws IOException {
        Path planPath = transaction.resolve("staging-plan.json");
        if (Files.notExists(planPath, LinkOption.NOFOLLOW_LINKS)) return false;

        var candidate = record.progress().candidate();
        try (var claim = bundles.open(record.saveOwnerId(), candidate.identity(), cancellation)) {
            var bundle = claim.bundle();
            try (var expected = LobbyTerrainInventory.open(record.saveOwnerId(), candidate.installationId(), bundle,
                    bundle.terrain(), cancellation)) {
                LobbyCopyPlanStore.requireMatches(planPath, expected, cancellation);
                expected.verifyCopy(transaction.resolve("staging"), false);
            }
        }
        return true;
    }

    private void verifyPayloadRoots(Path transaction, PrimaryLobbyJournalStore.Journal journal, boolean partial,
            IoCancellation cancellation) throws IOException {
        try (var paths = Files.list(transaction)) {
            for (var children = paths.iterator(); children.hasNext();) {
                Path child = children.next();
                cancellation.check();
                String name = child.getFileName().toString();
                if (!PAYLOADS.contains(name) && !name.equals("transaction.json") && !name.equals("cleanup.json")
                        && !name.equals("staging-plan.json") && !name.equals("staging-plan-pages")
                        && !name.equals(LobbyQuarantineInventory.FILE)) {
                    throw invalid("Unknown primary lobby transaction entry " + child);
                }
            }
        }
        for (String payload : PAYLOADS) {
            if (partial && payload.equals("staging")) continue;
            Path path = transaction.resolve(payload);
            PrimaryLobbyFiles.checkDirectories(path);
            if (!PrimaryLobbyFiles.exists(path)) continue;
            try (var files = Files.list(path)) {
                for (var children = files.iterator(); children.hasNext();) {
                    Path child = children.next();
                    cancellation.check();
                    var name = child.getFileName().toString();
                    var directory = journal.directories().stream().filter(progress -> progress.name().equals(name)).findFirst();
                    if (payload.equals("move-probe") || directory.isEmpty()) throw invalid("Unknown primary lobby payload " + child);
                    String expected = payload.equals("backup") ? directory.get().originalDigest() : directory.get().candidateDigest();
                    if (expected == null || !expected.equals(PrimaryLobbyFiles.treeDigest(child, cancellation))) {
                        throw invalid("Changed primary lobby payload " + child);
                    }
                }
            }
        }
        if (journal.phase() == Phase.COMMITTED) {
            Path backup = journal.previous() == null ? root.resolve("migration-original") : transaction.resolve("backup");
            for (var directory : journal.directories()) {
                if (!Objects.equals(directory.originalDigest(), PrimaryLobbyFiles.treeDigest(backup.resolve(directory.name()), cancellation))) {
                    throw invalid("Primary lobby backup does not match its transaction " + backup);
                }
            }
        }
    }

    private static IOException invalid(String message) { return new PrimaryLobbyInstaller.IdentityException(message); }
}
