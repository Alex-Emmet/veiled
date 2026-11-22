package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Phase;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyTransactionRecord.CleanupState;

final class PrimaryLobbyRetention {
    private static final List<String> PAYLOADS = List.of("backup", "discarded", "staging", "move-probe");

    record Entry(String path, boolean directory, long length, String sha256) {
        Entry {
            if (path.isEmpty() || path.startsWith("/") || path.contains("\\")
                    || List.of(path.split("/", -1)).stream().anyMatch(part -> part.isEmpty() || part.equals(".") || part.equals(".."))
                    || !PAYLOADS.contains(path.split("/", 2)[0])
                    || (directory ? length != 0 || sha256 != null : length < 0 || !PrimaryLobbyFiles.isDigest(sha256))) {
                throw new IllegalArgumentException("Invalid primary lobby cleanup inventory entry");
            }
        }
    }

    record CleanupIntent(java.util.UUID owner, java.util.UUID installation, boolean deleting, List<Entry> entries) {
        CleanupIntent {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(installation);
            entries = List.copyOf(entries);
            if (entries.stream().map(Entry::path).distinct().count() != entries.size()) {
                throw new IllegalArgumentException("Duplicate cleanup inventory paths");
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
                if (cleaned.cleanupState() == CleanupState.CLEANUP_COMPLETE) store.archive(owner, cleaned);
            }
        }
    }

    private PrimaryLobbyTransactionRecord clean(PrimaryLobbyTransactionRecord record, IoCancellation cancellation)
            throws IOException {
        var journal = record.progress();
        Path transaction = store.transactionPath(journal.id()).getParent();
        Path quarantine = transaction.resolve("quarantine");
        Path intentPath = transaction.resolve("cleanup.json");
        CleanupIntent intent;
        if (record.cleanupState() == CleanupState.RETAINED) {
            checkpoint.reached("cleanup-stable-backup");
            boolean partial = journal.phase() == Phase.ROLLED_BACK && journal.directories().stream()
                .anyMatch(directory -> directory.candidateDigest() == null) && PrimaryLobbyFiles.exists(transaction.resolve("staging"));
            if (partial && !verifyInterruptedCopy(record, transaction, cancellation)) return record;

            verifyPayloadRoots(transaction, journal, partial, cancellation);
            var entries = new ArrayList<Entry>();
            for (String payload : PAYLOADS) entries.addAll(inventory(transaction, payload, cancellation));
            intent = new CleanupIntent(record.saveOwnerId(), journal.id(), false, entries);
            if (PrimaryLobbyFiles.exists(intentPath)) {
                if (!intent.equals(PrimaryLobbyJournalStore.read(intentPath, CleanupIntent.class))) {
                    throw invalid("Conflicting primary lobby cleanup intent " + transaction);
                }
            } else {
                PrimaryLobbyJournalStore.write(intentPath, CleanupIntent.class, intent);
            }
            var updated = record.update(journal, CleanupState.CLEANUP_INTENT);
            store.replace(record, updated);
            record = updated;
        } else {
            intent = PrimaryLobbyJournalStore.read(intentPath, CleanupIntent.class);
        }
        if (!record.saveOwnerId().equals(intent.owner()) || !journal.id().equals(intent.installation())) {
            throw invalid("Foreign primary lobby cleanup intent " + transaction);
        }

        PrimaryLobbyFiles.mkdir(quarantine);
        if (!intent.deleting()) {
            for (String payload : PAYLOADS) {
                var expected = intent.entries().stream()
                    .filter(entry -> entry.path().equals(payload) || entry.path().startsWith(payload + "/")).toList();
                var source = inventory(transaction, payload, cancellation);
                var target = inventory(quarantine, payload, cancellation);
                if (expected.isEmpty() && source.isEmpty() && target.isEmpty()) continue;
                if (source.equals(expected) && !source.isEmpty() && target.isEmpty()) {
                    PrimaryLobbyFiles.move(transaction.resolve(payload), quarantine.resolve(payload));
                    checkpoint.reached("after-quarantine-" + payload);
                } else if (!source.isEmpty() || !target.equals(expected)) {
                    throw invalid("Primary lobby quarantine contents do not match their intent " + transaction);
                }
            }
            verifyDeleting(transaction, quarantine, intent, cancellation);
            intent = new CleanupIntent(intent.owner(), intent.installation(), true, intent.entries());
            PrimaryLobbyJournalStore.write(intentPath, CleanupIntent.class, intent);
        }

        verifyDeleting(transaction, quarantine, intent, cancellation);
        try (var walk = Files.walk(quarantine)) {
            for (Path entry : walk.sorted(Comparator.reverseOrder()).toList()) {
                cancellation.check();
                Files.delete(entry);
                DurableFiles.forceDirectory(entry.getParent());
                checkpoint.reached("after-cleanup-delete");
            }
        }
        var finished = record.update(journal, CleanupState.CLEANUP_COMPLETE);
        store.replace(record, finished);
        return finished;
    }

    private static void verifyDeleting(Path transaction, Path quarantine, CleanupIntent intent,
            IoCancellation cancellation) throws IOException {
        Map<String, Entry> expected = new HashMap<>();
        intent.entries().forEach(entry -> expected.put(entry.path(), entry));
        try (var paths = Files.list(quarantine)) {
            for (Path child : paths.toList()) {
                String payload = child.getFileName().toString();
                if (!PAYLOADS.contains(payload)) throw invalid("Unknown primary lobby quarantine payload " + child);
                for (Entry entry : inventory(quarantine, payload, cancellation)) {
                    if (!entry.equals(expected.get(entry.path()))) throw invalid("Changed primary lobby quarantine entry " + entry.path());
                }
            }
        }
        for (String payload : PAYLOADS) {
            if (PrimaryLobbyFiles.exists(transaction.resolve(payload))) {
                throw invalid("Primary lobby payload reappeared before cleanup " + transaction.resolve(payload));
            }
        }
    }

    private boolean verifyInterruptedCopy(PrimaryLobbyTransactionRecord record, Path transaction, IoCancellation cancellation)
            throws IOException {
        Path planPath = transaction.resolve("staging-plan.json");
        if (Files.notExists(planPath, LinkOption.NOFOLLOW_LINKS)) return false;

        var candidate = record.progress().candidate();
        var plan = LobbyCopyPlanStore.read(planPath, cancellation);
        if (!plan.saveOwnerId().equals(record.saveOwnerId()) || !plan.operationId().equals(candidate.installationId())
                || !plan.identity().equals(candidate.identity())) {
            throw invalid("Foreign primary lobby staging plan " + planPath);
        }
        try (var claim = bundles.open(record.saveOwnerId(), candidate.identity(), cancellation)) {
            var bundle = claim.bundle();
            var dimension = bundle.terrain();
            var expected = LobbyCopyPlan.terrain(record.saveOwnerId(), candidate.installationId(), bundle, dimension, cancellation);
            if (!plan.equals(expected)) throw invalid("Staging plan differs from the sealed terrain " + planPath);

            plan.requirePartial(transaction.resolve("staging"), dimension, cancellation);
        }
        return true;
    }

    private void verifyPayloadRoots(Path transaction, PrimaryLobbyJournalStore.Journal journal, boolean partial,
            IoCancellation cancellation) throws IOException {
        try (var paths = Files.list(transaction)) {
            for (Path child : paths.toList()) {
                String name = child.getFileName().toString();
                if (!PAYLOADS.contains(name) && !name.equals("transaction.json") && !name.equals("cleanup.json")
                        && !name.equals("staging-plan.json") && !name.equals("staging-plan-pages")) {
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
                for (Path child : files.toList()) {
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

    private static List<Entry> inventory(Path root, String payload, IoCancellation cancellation) throws IOException {
        Path path = root.resolve(payload);
        PrimaryLobbyFiles.checkDirectories(path);
        if (!PrimaryLobbyFiles.exists(path)) return List.of();

        var entries = new ArrayList<Entry>();
        try (var walk = Files.walk(path)) {
            for (Path file : walk.sorted().toList()) {
                cancellation.check();
                String relative = PackagePaths.relative(root, file);
                if (Files.isDirectory(file, LinkOption.NOFOLLOW_LINKS)) {
                    entries.add(new Entry(relative, true, 0, null));
                } else {
                    PrimaryLobbyFiles.checkFile(file);
                    entries.add(new Entry(relative, false, Files.size(file), fileDigest(file, cancellation)));
                }
            }
        }
        return List.copyOf(entries);
    }

    private static String fileDigest(Path file, IoCancellation cancellation) throws IOException {
        var digest = PackageHashes.sha256Digest();
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] buffer = new byte[64 * 1024];
            for (int read; (read = input.read(buffer)) >= 0;) {
                cancellation.check();
                digest.update(buffer, 0, read);
            }
        }
        return java.util.HexFormat.of().formatHex(digest.digest());
    }

    private static IOException invalid(String message) { return new PrimaryLobbyInstaller.IdentityException(message); }
}
