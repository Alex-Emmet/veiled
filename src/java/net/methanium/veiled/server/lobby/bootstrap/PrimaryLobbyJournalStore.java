package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonObject;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.util.List;
import java.util.Objects;
import java.util.UUID;

final class PrimaryLobbyJournalStore {
    static final List<String> DIRECTORIES = List.of("region", "entities", "poi");
    private static final int MAX_BYTES = 32 * 1024;
    private static final Gson JSON = ExactIntegers.configure(new GsonBuilder()).create();

    enum Phase { PREPARING, STAGED, CUTOVER, INSTALLED, COMMITTED, ROLLING_BACK, ROLLED_BACK }
    enum Step { UNTOUCHED, BACKUP_INTENT, BACKED_UP, INSTALL_INTENT, INSTALLED }

    record DirectoryProgress(String name, String originalDigest, String candidateDigest, Step step) {
        DirectoryProgress {
            if (!DIRECTORIES.contains(name)
                    || originalDigest != null && !PrimaryLobbyFiles.isDigest(originalDigest)
                    || candidateDigest != null && !PrimaryLobbyFiles.isDigest(candidateDigest)) {
                throw new IllegalArgumentException("Invalid primary lobby directory record");
            }
            Objects.requireNonNull(step);
        }

        DirectoryProgress step(Step next) {
            return new DirectoryProgress(name, originalDigest, candidateDigest, next);
        }

        DirectoryProgress staged(String digest) {
            return new DirectoryProgress(name, originalDigest, Objects.requireNonNull(digest), step);
        }
    }

    record Journal(PrimaryLobbyReceipt candidate, PrimaryLobbyReceipt previous, Phase phase,
            List<DirectoryProgress> directories) {
        Journal {
            Objects.requireNonNull(candidate);
            Objects.requireNonNull(phase);
            directories = List.copyOf(directories);
            if (previous != null && (!previous.saveOwnerId().equals(candidate.saveOwnerId())
                    || previous.installationId().equals(candidate.installationId()))) {
                throw new IllegalArgumentException("Invalid prior primary lobby receipt");
            }
            if (!directories.stream().map(DirectoryProgress::name).toList().equals(DIRECTORIES)) {
                throw new IllegalArgumentException("Invalid primary lobby directory inventory");
            }
            for (var directory : directories) {
                if (directory.step() != Step.UNTOUCHED && directory.candidateDigest() == null
                        || phase == Phase.STAGED && directory.candidateDigest() == null
                        || (phase == Phase.PREPARING || phase == Phase.STAGED) && directory.step() != Step.UNTOUCHED
                        || (phase == Phase.INSTALLED || phase == Phase.COMMITTED) && directory.step() != Step.INSTALLED) {
                    throw new IllegalArgumentException("Invalid primary lobby transaction progress");
                }
            }
        }

        boolean terminal() {
            return phase == Phase.COMMITTED || phase == Phase.ROLLED_BACK;
        }

        UUID id() {
            return candidate.installationId();
        }

        Journal phase(Phase next) {
            return new Journal(candidate, previous, next, directories);
        }

        Journal directory(DirectoryProgress progress) {
            var changed = new java.util.ArrayList<>(directories);
            changed.set(DIRECTORIES.indexOf(progress.name()), progress);
            return new Journal(candidate, previous, phase, changed);
        }
    }

    private final Path root;
    private final PrimaryLobbyInstaller.Checkpoint checkpoint;

    PrimaryLobbyJournalStore(Path root) {
        this(root, name -> {});
    }

    PrimaryLobbyJournalStore(Path root, PrimaryLobbyInstaller.Checkpoint checkpoint) {
        this.root = root;
        this.checkpoint = checkpoint;
    }

    private record LegacyOwner(UUID ownerId, String purpose) {}

    private record LegacyIdentity(String releaseId, String templateId, long metadataRevision, long artifactRevision,
            String releaseManifestSha256) {
        LobbyReleaseIdentity current() {
            return new LobbyReleaseIdentity(releaseId, templateId, metadataRevision, artifactRevision, releaseManifestSha256);
        }
    }

    private record LegacyReceipt(UUID saveOwnerId, UUID installationId, LegacyIdentity identity,
            String primaryDimension, String verifiedBundleId) {
        PrimaryLobbyReceipt current() {
            return new PrimaryLobbyReceipt(saveOwnerId, installationId, identity.current(), primaryDimension, verifiedBundleId);
        }
    }

    private record LegacyDirectory(String name, String originalDigest, String candidateDigest, String step) {
        DirectoryProgress current() { return new DirectoryProgress(name, originalDigest, candidateDigest, Step.valueOf(step)); }
    }

    private record LegacyJournal(LegacyReceipt candidate, LegacyReceipt previous, String phase, List<LegacyDirectory> directories) {
        Journal current() {
            return new Journal(candidate.current(), previous == null ? null : previous.current(), Phase.valueOf(phase),
                directories.stream().map(LegacyDirectory::current).toList());
        }
    }

    private record Migration(UUID ownerId, UUID indexId, UUID epoch, String legacyDigest) {}

    Journal journal() throws IOException {
        var owner = read(root.resolve("owner.json"), PrimaryLobbyOwnership.class);
        if (owner.layout() == PrimaryLobbyOwnership.Layout.LEGACY) return legacyJournal();
        var index = index(owner);
        return index.activeInstallationId() == null ? null : transaction(owner, index.activeInstallationId()).progress();
    }

    Journal legacyJournal() throws IOException {
        return readOptional(root.resolve("journal.json"), Journal.class);
    }

    PrimaryLobbyOwnership migrate(PrimaryLobbyOwnership owner) throws IOException {
        MetadataWriteSlots.enable(root);
        reconcileOwnedSlots(owner);
        if (owner.layout() == PrimaryLobbyOwnership.Layout.INDEXED) {
            var index = index(owner);
            requireOwner(owner, installed());
            requireOwner(owner, lastReady());
            var stable = lastStable();
            if (stable != null) requireOwner(owner, stable.installation());
            for (UUID id : index.knownInstallationIds()) transaction(owner, id);
            establish(index);
            var descriptor = pagedIndex();
            if (descriptor != null) new PrimaryLobbyIndexPages(root).reclaim(descriptor);
            upgradeLegacyReceipt(root.resolve("installed.json"));
            upgradeLegacyReceipt(root.resolve("last-ready.json"));
            return owner;
        }
        var legacy = legacyJournal();
        var installed = installed();
        requireOwner(owner, installed);
        var lastReady = lastReady();
        requireOwner(owner, lastReady);
        if (lastStable() != null) throw invalid("Legacy primary lobby has an unexpected stable receipt");
        if (legacy != null) {
            requireOwner(owner, legacy.candidate());
            requireOwner(owner, legacy.previous());
        }
        if (legacy == null && installed != null || legacy != null && legacy.terminal()
                && !Objects.equals(installed, legacy.phase() == Phase.COMMITTED ? legacy.candidate() : legacy.previous())) {
            throw invalid("Legacy deployment journal does not match the installed receipt");
        }

        var sourceFiles = List.of("owner.json", "journal.json", "installed.json", "last-ready.json");
        var originals = new java.util.LinkedHashMap<String, String>();
        for (String file : sourceFiles) {
            Path path = root.resolve(file);
            if (PrimaryLobbyFiles.exists(path)) originals.put(file, new String(bytes(path), StandardCharsets.UTF_8));
        }
        String digest = PrimaryLobbyFiles.digest(JSON.toJson(originals).getBytes(StandardCharsets.UTF_8));
        Path intent = root.resolve("metadata-migration.json");
        var migration = readOptional(intent, Migration.class);
        if (migration == null) {
            if (PrimaryLobbyFiles.exists(indexPath())) throw invalid("Deployment index has no migration intent");
            migration = new Migration(owner.ownerId(), UUID.randomUUID(), UUID.randomUUID(), digest);
            write(intent, Migration.class, migration);
        } else if (!owner.ownerId().equals(migration.ownerId()) || !digest.equals(migration.legacyDigest())) {
            throw invalid("Primary lobby migration intent does not match legacy metadata");
        }

        var archive = root.resolve("metadata-legacy");
        PrimaryLobbyFiles.mkdir(archive);
        for (var original : originals.entrySet()) {
            var target = archive.resolve(original.getKey());
            if (!PrimaryLobbyFiles.exists(target)) {
                PrimaryLobbyFiles.write(target, original.getValue());
            } else if (!original.getValue().equals(new String(bytes(target), StandardCharsets.UTF_8))) {
                throw invalid("Primary lobby legacy metadata archive differs from its source");
            }
        }
        if (legacy != null) {
            var record = PrimaryLobbyTransactionRecord.create(legacy);
            var path = transactionPath(legacy.id());
            if (legacy.phase() == Phase.COMMITTED && legacy.candidate().equals(lastReady)
                    && (!PrimaryLobbyFiles.exists(path.getParent()) || migratedCleanupComplete(path.getParent(), record))) {
                record = record.update(legacy, PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE);
            }
            PrimaryLobbyFiles.mkdir(path.getParent());
            if (PrimaryLobbyFiles.exists(path)) {
                if (!record.equals(read(path, PrimaryLobbyTransactionRecord.class))) {
                    throw invalid("Conflicting transaction record during metadata migration");
                }
            } else {
                write(path, PrimaryLobbyTransactionRecord.class, record);
            }
        }
        var indexed = owner.indexed(migration.indexId(), migration.epoch());
        var index = new PrimaryLobbyTransactionIndex(owner.ownerId(), indexed.indexId(), indexed.migrationEpoch(), 0,
            legacy == null ? null : legacy.id(), legacy == null ? List.of() : List.of(legacy.id()));
        if (PrimaryLobbyFiles.exists(indexPath())) {
            if (!index.equals(index(indexed))) throw invalid("Conflicting deployment index during metadata migration");
        } else {
            writeIndex(index);
        }
        write(root.resolve("owner.json"), PrimaryLobbyOwnership.class, indexed);
        upgradeLegacyReceipt(root.resolve("installed.json"));
        upgradeLegacyReceipt(root.resolve("last-ready.json"));
        return indexed;
    }

    private void reconcileOwnedSlots(PrimaryLobbyOwnership owner) throws IOException {
        reconcileSlot(root.resolve("owner.json"), PrimaryLobbyOwnership.class, false);
        reconcileSlot(root.resolve("installed.json"), PrimaryLobbyReceipt.class, true);
        reconcileSlot(root.resolve("last-ready.json"), PrimaryLobbyReceipt.class, true);
        reconcileSlot(root.resolve("last-stable.json"), StableLobbyReceipt.class, true);
        reconcileSlot(root.resolve("metadata-migration.json"), Migration.class, owner.indexId() == null);
        if (MetadataWriteSlots.present(indexPath())) {
            if (owner.indexId() != null || PrimaryLobbyFiles.exists(indexPath())) readIndex();
            MetadataWriteSlots.reconcile(indexPath());
        }
        if (owner.indexId() == null) return;

        for (UUID id : index(owner).knownInstallationIds()) {
            Path record = transactionPath(id);
            reconcileSlot(record, PrimaryLobbyTransactionRecord.class, false);
            reconcileSlot(record.resolveSibling("cleanup.json"), PrimaryLobbyRetention.CleanupIntent.class,
                transaction(owner, id).cleanupState() == PrimaryLobbyTransactionRecord.CleanupState.RETAINED);
            Path stagingPlan = record.resolveSibling("staging-plan.json");
            LobbyCopyPlanStore.reconcile(stagingPlan, true);
        }
    }

    static <T> void reconcileSlot(Path path, Class<T> type, boolean absentAllowed) throws IOException {
        if (!MetadataWriteSlots.present(path)) return;

        if (!absentAllowed || PrimaryLobbyFiles.exists(path)) read(path, type);
        MetadataWriteSlots.reconcile(path);
    }

    private void establish(PrimaryLobbyTransactionIndex index) throws IOException {
        DurableFiles.forceFile(indexPath());
        DurableFiles.forceFile(root.resolve("owner.json"));
        if (installed() != null) DurableFiles.forceFile(root.resolve("installed.json"));
        if (index.activeInstallationId() != null) {
            Path record = transactionPath(index.activeInstallationId());
            DurableFiles.forceFile(record);
            DurableFiles.forceDirectory(record.getParent());
        }
        DurableFiles.forceDirectory(root);
    }

    private void upgradeLegacyReceipt(Path path) throws IOException {
        if (!PrimaryLobbyFiles.exists(path)) return;
        var receipt = read(path, PrimaryLobbyReceipt.class);
        if (!StrictJson.parse(bytes(path)).has("documentType")) write(path, PrimaryLobbyReceipt.class, receipt);
    }

    private boolean migratedCleanupComplete(Path directory, PrimaryLobbyTransactionRecord record) throws IOException {
        var existing = readOptional(directory.resolve("transaction.json"), PrimaryLobbyTransactionRecord.class);
        return existing != null && existing.equals(record.update(record.progress(),
            PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE));
    }

    PrimaryLobbyTransactionIndex index(PrimaryLobbyOwnership owner) throws IOException {
        var index = readIndex();
        if (!index.saveOwnerId().equals(owner.ownerId()) || !index.indexId().equals(owner.indexId())
                || !index.migrationEpoch().equals(owner.migrationEpoch())) {
            throw invalid("Deployment index does not match the save owner");
        }
        return index;
    }

    private PrimaryLobbyIndexPages.Root pagedIndex() throws IOException {
        if (!"primary-lobby-index-root".equals(storedDocumentType(indexPath()))) return null;
        return read(indexPath(), PrimaryLobbyIndexPages.Root.class);
    }

    private PrimaryLobbyTransactionIndex readIndex() throws IOException {
        var descriptor = pagedIndex();
        return descriptor == null ? read(indexPath(), PrimaryLobbyTransactionIndex.class)
            : new PrimaryLobbyIndexPages(root).read(descriptor);
    }

    private void writeIndex(PrimaryLobbyTransactionIndex index) throws IOException {
        var descriptor = new PrimaryLobbyIndexPages(root).write(index);
        write(indexPath(), PrimaryLobbyIndexPages.Root.class, descriptor, checkpoint);
    }

    PrimaryLobbyTransactionRecord transaction(PrimaryLobbyOwnership owner, UUID id) throws IOException {
        var record = read(transactionPath(id), PrimaryLobbyTransactionRecord.class);
        if (!record.saveOwnerId().equals(owner.ownerId()) || !record.progress().id().equals(id)) {
            throw invalid("Transaction record does not match its deployment index");
        }
        return record;
    }

    void begin(Journal journal, PrimaryLobbyInstaller.Checkpoint checkpoint) throws IOException {
        var owner = read(root.resolve("owner.json"), PrimaryLobbyOwnership.class);
        requireOwner(owner, journal.candidate());
        var index = index(owner);
        var id = journal.id();
        if (journal.phase() != Phase.PREPARING) throw invalid("Cannot activate a progressed primary lobby transaction");
        var next = index.activate(id);
        Path path = transactionPath(id);
        PrimaryLobbyFiles.mkdir(path.getParent());
        if (PrimaryLobbyFiles.exists(path)) throw invalid("Primary lobby transaction already exists");
        write(path, PrimaryLobbyTransactionRecord.class, PrimaryLobbyTransactionRecord.create(journal));
        checkpoint.reached("before-index-activation");
        replaceIndex(owner, index, next);
    }

    void journal(Journal journal) throws IOException {
        var owner = read(root.resolve("owner.json"), PrimaryLobbyOwnership.class);
        var index = index(owner);
        var id = journal.id();
        if (!id.equals(index.activeInstallationId())) throw invalid("No matching active primary lobby transaction");
        var prior = transaction(owner, id);
        if (!prior.progress().candidate().equals(journal.candidate())
                || !Objects.equals(prior.progress().previous(), journal.previous())) {
            throw invalid("Primary lobby journal targets a different installation");
        }
        replace(prior, prior.update(journal, prior.cleanupState()));
    }

    void clearActive(PrimaryLobbyOwnership owner, Journal journal) throws IOException {
        var index = index(owner);
        if (!journal.id().equals(index.activeInstallationId()) || !journal.terminal()
                || !journal.equals(transaction(owner, journal.id()).progress())
                || !Objects.equals(installed(), journal.phase() == Phase.COMMITTED ? journal.candidate() : journal.previous())) {
            throw invalid("Cannot clear an unsettled primary lobby transaction");
        }
        replaceIndex(owner, index, index.clear());
    }

    void replace(PrimaryLobbyTransactionRecord prior, PrimaryLobbyTransactionRecord next) throws IOException {
        Path path = transactionPath(prior.progress().id());
        if (!prior.equals(read(path, PrimaryLobbyTransactionRecord.class))) throw invalid("Stale primary lobby transaction");
        write(path, PrimaryLobbyTransactionRecord.class, next, checkpoint);
    }

    void archive(PrimaryLobbyOwnership owner, PrimaryLobbyTransactionRecord record) throws IOException {
        var id = record.progress().id();
        var installed = installed();
        if (!record.progress().terminal() || record.cleanupState() != PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE
                || installed != null && id.equals(installed.installationId())) {
            throw invalid("Cannot compact an unsettled, uncleaned, or installed primary lobby transaction");
        }
        var index = index(owner);
        var next = index.archive(id);
        Path path = root.resolve("history").resolve(id + ".json");
        PrimaryLobbyFiles.mkdir(path.getParent());
        if (PrimaryLobbyFiles.exists(path)) {
            if (!record.equals(read(path, PrimaryLobbyTransactionRecord.class))) throw invalid("Conflicting transaction history");
        } else {
            write(path, PrimaryLobbyTransactionRecord.class, record);
        }
        replaceIndex(owner, index, next);
    }

    void verifyArchived(PrimaryLobbyTransactionRecord record) throws IOException {
        var path = root.resolve("history").resolve(record.progress().id() + ".json");
        if (!record.equals(read(path, PrimaryLobbyTransactionRecord.class))) throw invalid("Conflicting transaction history");
    }

    private void replaceIndex(PrimaryLobbyOwnership owner, PrimaryLobbyTransactionIndex prior,
            PrimaryLobbyTransactionIndex next) throws IOException {
        if (!prior.equals(index(owner))) throw invalid("Stale primary lobby deployment index");
        writeIndex(next);
    }

    private Path indexPath() { return root.resolve("deployment-index.json"); }

    Path transactionPath(UUID id) {
        return root.resolve("transactions").resolve(id.toString()).resolve("transaction.json");
    }

    PrimaryLobbyReceipt installed() throws IOException {
        return readOptional(root.resolve("installed.json"), PrimaryLobbyReceipt.class);
    }

    void installed(PrimaryLobbyReceipt receipt) throws IOException {
        Path file = root.resolve("installed.json");
        if (receipt != null) {
            write(file, PrimaryLobbyReceipt.class, receipt);
        } else if (PrimaryLobbyFiles.exists(file)) {
            PrimaryLobbyFiles.checkFile(file);
            Files.delete(file);
            DurableFiles.forceDirectory(root);
        }
    }

    PrimaryLobbyReceipt lastReady() throws IOException {
        return readOptional(root.resolve("last-ready.json"), PrimaryLobbyReceipt.class);
    }

    StableLobbyReceipt lastStable() throws IOException {
        return readOptional(root.resolve("last-stable.json"), StableLobbyReceipt.class);
    }

    void forceLastStable() throws IOException {
        Path path = root.resolve("last-stable.json");
        PrimaryLobbyFiles.checkFile(path);
        DurableFiles.forceFile(path);
        DurableFiles.forceDirectory(root);
    }

    void lastStable(StableLobbyReceipt receipt) throws IOException {
        write(root.resolve("last-stable.json"), StableLobbyReceipt.class, receipt);
    }

    private static void requireOwner(PrimaryLobbyOwnership owner, PrimaryLobbyReceipt receipt) throws IOException {
        if (receipt != null && !owner.ownerId().equals(receipt.saveOwnerId())) throw invalid("Foreign primary lobby receipt");
    }

    private static <T> T readOptional(Path file, Class<T> type) throws IOException {
        try {
            return read(file, type);
        } catch (NoSuchFileException absent) {
            return null;
        }
    }

    static <T> void write(Path file, Class<T> type, T value) throws IOException {
        write(file, type, value, name -> {});
    }

    static <T> void write(Path file, Class<T> type, T value, PrimaryLobbyInstaller.Checkpoint checkpoint) throws IOException {
        var envelope = new JsonObject();
        envelope.addProperty("documentType", documentType(type));
        envelope.addProperty("formatVersion", 1);
        envelope.add("payload", JSON.toJsonTree(value));
        String content = JSON.toJson(envelope);
        if (content.getBytes(StandardCharsets.UTF_8).length > sizeLimit(file)) {
            throw invalid("Oversized primary lobby metadata " + file);
        }
        reconcileSlot(file, type, true);
        PrimaryLobbyFiles.write(file, content, checkpoint);
    }

    static <T> T read(Path file, Class<T> type) throws IOException {
        return decodeDocument(file, type, bytes(file));
    }

    static <T> T readVerified(Path file, Class<T> type, String expectedDigest) throws IOException {
        byte[] metadata = bytes(file);
        if (!expectedDigest.equals(PrimaryLobbyFiles.digest(metadata))) {
            throw invalid("Primary lobby metadata digest differs from its inventory: " + file);
        }
        return decodeDocument(file, type, metadata);
    }

    static String storedDocumentType(Path file) throws IOException {
        var document = StrictJson.parse(bytes(file));
        var type = document.get("documentType");
        if (type == null || !type.isJsonPrimitive() || !type.getAsJsonPrimitive().isString())
            throw invalid("Missing primary lobby metadata type " + file);
        return type.getAsString();
    }

    private static <T> T decodeDocument(Path file, Class<T> type, byte[] metadata) throws IOException {
        try {
            var value = StrictJson.parse(metadata);
            if (value.has("documentType") || value.has("formatVersion") || value.has("payload")) {
                if (!value.keySet().equals(Set.of("documentType", "formatVersion", "payload"))
                        || !new com.google.gson.JsonPrimitive(documentType(type)).equals(value.get("documentType"))
                        || StrictJson.integer(value, "formatVersion") != 1 || !value.get("payload").isJsonObject()) {
                    throw invalid("Unsupported or invalid primary lobby metadata envelope " + file);
                }
                return decode(value.getAsJsonObject("payload"), type, file);
            }
            if (type == PrimaryLobbyOwnership.class) {
                var legacy = decode(value, LegacyOwner.class, file);
                return type.cast(new PrimaryLobbyOwnership(legacy.ownerId(), legacy.purpose()));
            }
            if (type == PrimaryLobbyReceipt.class) return type.cast(decode(value, LegacyReceipt.class, file).current());
            if (type == Journal.class) return type.cast(decode(value, LegacyJournal.class, file).current());
            throw invalid("Primary lobby document requires a versioned envelope " + file);
        } catch (PrimaryLobbyInstaller.IdentityException invalid) {
            throw invalid;
        } catch (IOException | RuntimeException invalid) {
            throw new PrimaryLobbyInstaller.IdentityException("Invalid primary lobby metadata " + file, invalid);
        }
    }

    private static <T> T decode(JsonObject value, Class<T> type, Path file) throws IOException {
        T decoded = JSON.fromJson(value, type);
        if (decoded == null || !JSON.toJsonTree(decoded).equals(value)) {
            throw invalid("Noncanonical primary lobby metadata " + file);
        }
        return decoded;
    }

    private static byte[] bytes(Path file) throws IOException {
        PrimaryLobbyFiles.checkFile(file);
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            int limit = sizeLimit(file);
            byte[] metadata = input.readNBytes(limit + 1);
            if (metadata.length > limit) throw invalid("Oversized primary lobby metadata " + file);
            return metadata;
        }
    }

    private static int sizeLimit(Path file) {
        if (file.getParent().getFileName().toString().endsWith("-plan-pages")) return 1024 * 1024;

        return switch (file.getFileName().toString()) {
            case "cleanup.json", "staging-plan.json", "copy-plan.json" -> 32 * 1024 * 1024;
            case "intent.json" -> file.getParent().getParent().getFileName().toString().equals("bundle-collection")
                ? 32 * 1024 * 1024 : MAX_BYTES;
            default -> MAX_BYTES;
        };
    }

    private static String documentType(Class<?> type) {
        if (type == PrimaryLobbyOwnership.class) return "primary-lobby-owner";
        if (type == PrimaryLobbyReceipt.class) return "primary-lobby-receipt";
        if (type == StableLobbyReceipt.class) return "primary-lobby-stable";
        if (type == PrimaryLobbyTransactionRecord.class) return "primary-lobby-transaction";
        if (type == PrimaryLobbyTransactionIndex.class) return "primary-lobby-index";
        if (type == PrimaryLobbyIndexPages.Root.class) return "primary-lobby-index-root";
        if (type == PrimaryLobbyRetention.CleanupIntent.class) return "primary-lobby-cleanup";
        if (type == PrimaryLobbyOfflineRestore.Intent.class) return "primary-lobby-offline-restore";
        if (type == BundleRepairIntent.class) return "primary-lobby-bundle-repair";
        if (type == LobbyCopyPlanStore.Descriptor.class) return "primary-lobby-copy-plan";
        if (type == LobbyCopyPlanStore.Page.class) return "primary-lobby-copy-page";
        if (type == LobbyCopyPlanStore.Root.class) return "primary-lobby-copy-root";
        if (type == LobbyCopyPlanStore.LinkedPage.class) return "primary-lobby-copy-linked-page";
        if (type == LobbyCopyProgress.class) return "primary-lobby-copy-progress";
        if (type == PrimaryLobbyAbandoned.Intent.class) return "primary-lobby-abandoned-quarantine";
        if (type == PrimaryLobbyLegacyMetadata.Intent.class) return "primary-lobby-legacy-metadata-quarantine";
        if (type == LobbyBundleCollection.Intent.class) return "primary-lobby-bundle-collection";
        if (type == Migration.class) return "primary-lobby-migration";
        throw new IllegalArgumentException("Unknown primary lobby metadata type " + type);
    }

    private static PrimaryLobbyInstaller.IdentityException invalid(String message) {
        return new PrimaryLobbyInstaller.IdentityException(message);
    }
}
