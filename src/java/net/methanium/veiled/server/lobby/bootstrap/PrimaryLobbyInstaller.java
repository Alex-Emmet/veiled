package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.content.HostContentSnapshot;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactIntegrityException;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;
import net.methanium.veiled.server.lobby.PrimaryLobbyHostContract;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CancellationException;

import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.DIRECTORIES;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.DirectoryProgress;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Journal;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Phase;
import static net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Step;

public final class PrimaryLobbyInstaller implements AutoCloseable {
    @FunctionalInterface
    interface Checkpoint {
        void reached(String checkpoint) throws IOException;
    }

    @FunctionalInterface
    private interface Operation<T> {
        T run(PrimaryLobbyOwnership owner) throws IOException;
    }

    private final Path primary, worldRoot, root;
    private final RetainedLobbyBundleStore bundles;
    private final LobbyBundleCollection bundleCollection;
    private final PrimaryLobbyCandidates candidates;
    private final PrimaryLobbyRetention retention;
    private final SpatialArtifactPins pins;
    private final PrimaryLobbyJournalStore store;
    private final Checkpoint checkpoint;
    private static final String RETENTION_OWNER = "primary-lobby-installer";
    private volatile Set<LobbyReleaseIdentity> retained = Set.of();
    private volatile boolean retentionComplete;
    private PrimaryLobbyCandidates.Preparation preparation;

    public PrimaryLobbyInstaller(Path primaryDimension, LobbyReleaseStore releases, Path worldRoot, SpatialArtifactPins pins) {
        this(primaryDimension, releases, worldRoot, pins, name -> {});
    }

    PrimaryLobbyInstaller(Path primaryDimension, LobbyReleaseStore releases, Path worldRoot, SpatialArtifactPins pins,
            Checkpoint checkpoint) {
        this.primary = primaryDimension.toAbsolutePath().normalize();
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.root = PrimaryLobbyOwnership.directory(primary);
        this.bundles = new RetainedLobbyBundleStore(root, this.worldRoot, pins, checkpoint, releases);
        this.candidates = new PrimaryLobbyCandidates(bundles, releases, pins);
        this.bundleCollection = new LobbyBundleCollection(root, bundles, pins, checkpoint);
        this.store = new PrimaryLobbyJournalStore(root, checkpoint);
        this.pins = pins;
        this.checkpoint = checkpoint;
        this.retention = new PrimaryLobbyRetention(root, store, bundles, checkpoint);
    }

    public void recover() throws IOException {
        recover(new IoCancellation());
    }

    void recover(IoCancellation cancellation) throws IOException {
        cancellation.check();
        if (!PrimaryLobbyOwnership.isEnrolled(primary)) return;
        exclusively(owner -> {
            recover(owner, cancellation);
            closePreparation();
            return null;
        });
    }

    public PreparedPrimaryLobbyInstallation stage(String selectedReleaseId) throws IOException {
        return stage(selectedReleaseId, new IoCancellation());
    }

    PreparedPrimaryLobbyInstallation stage(String selectedReleaseId, IoCancellation cancellation) throws IOException {
        return stageResolved(resolveCandidate(selectedReleaseId, Optional.empty(), null, cancellation), cancellation);
    }

    PrimaryLobbyCandidates.Resolved resolveCandidate(String selected, Optional<LobbyReleaseIdentity> pinned,
            PrimaryLobbyHostContract host, IoCancellation cancellation) throws IOException {
        return resolveCandidate(selected, pinned, host, null, cancellation);
    }

    PrimaryLobbyCandidates.Resolved resolveCandidate(String selected, Optional<LobbyReleaseIdentity> pinned,
            PrimaryLobbyHostContract host, HostContentSnapshot content, IoCancellation cancellation) throws IOException {
        cancellation.check();
        return exclusively(owner -> {
            if (preparation != null) throw new IdentityException("A primary lobby preparation already owns the bundle");
            if (primary.startsWith(worldRoot) || worldRoot.startsWith(primary)) {
                throw new IOException("Primary lobby source and save overlap");
            }
            recover(owner, cancellation);
            var index = store.index(owner);
            if (!index.hasCapacityForInstallation()) throw PrimaryLobbyCapacityException.report(root, index, cancellation);

            preparation = candidates.resolve(owner.ownerId(), selected, pinned, host, content, fallback(owner), cancellation);
            return preparation.resolved();
        });
    }

    PreparedPrimaryLobbyInstallation stageResolved(PrimaryLobbyCandidates.Resolved resolved,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        return exclusively(owner -> {
            final var index = store.index(owner);
            if (index.activeInstallationId() != null) throw new IdentityException("Unsettled primary lobby transaction");
            cancellation.check();
            if (!index.hasCapacityForInstallation()) throw PrimaryLobbyCapacityException.report(root, index, cancellation);
            if (preparation == null || preparation.resolved() != resolved
                    || !preparation.claim().bundle().identity().equals(resolved.identity())) {
                throw new IdentityException("Primary lobby preparation no longer owns the assessed bundle");
            }
            var accepted = preparation;
            try {
                return stageCopy(owner, resolved, cancellation);
            } catch (CandidateContentRejected unusable) {
                recover(owner, cancellation);
                closePreparation();
                if (accepted.fallback()) throw unusable;

                preparation = candidates.fallback(owner.ownerId(), resolved.selection(), accepted.host(), accepted.content(),
                    fallback(owner), unusable, cancellation);
                return stageCopy(owner, preparation.resolved(), cancellation);
            }
        });
    }

    private List<PrimaryLobbyReceipt> fallback(PrimaryLobbyOwnership owner) throws IOException {
        var stable = stable(owner);
        if (stable != null) return List.of(stable.installation());

        var legacy = receipt(owner, store.lastReady());
        return legacy == null ? List.of() : List.of(legacy);
    }

    private PreparedPrimaryLobbyInstallation stageCopy(PrimaryLobbyOwnership owner, PrimaryLobbyCandidates.Resolved resolved,
            IoCancellation cancellation) throws IOException {
        var previous = receipt(owner, store.installed());
        var identity = resolved.identity();
        var bundle = resolved.bundle();
        var candidate = new PrimaryLobbyReceipt(owner.ownerId(), UUID.randomUUID(), identity,
            PrimaryLobbyReceipt.DIMENSION, identity.releaseManifestSha256());
        String stem;
        try {
            stem = bundle.runtimeStem();
        } catch (NoSuchFileException | LobbyArtifactIntegrityException invalid) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                "Cannot read the assessed lobby template stem", invalid);
        }
        if (!resolved.stem().equals(stem)) {
            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                "Primary lobby template stem changed after assessment", null);
        }
        var directories = new ArrayList<DirectoryProgress>();
        for (String name : DIRECTORIES) {
            directories.add(new DirectoryProgress(name, PrimaryLobbyFiles.treeDigest(primary.resolve(name), cancellation),
                null, Step.UNTOUCHED));
        }
        var journal = new Journal(candidate, previous, Phase.PREPARING, directories);
        cancellation.check();
        Path staging = staging(journal);
        Path terrain = bundle.terrain();
        try (var copyPlan = LobbyTerrainInventory.open(owner.ownerId(), journal.id(), bundle, terrain, cancellation)) {
            copyPlan.requireSpace(root);
            store.begin(journal, checkpoint);
            Path planPath = transaction(journal).resolve("staging-plan.json");
            LobbyCopyPlanStore.write(planPath, copyPlan, cancellation);
            checkpoint.reached("preparing");
            LobbyCopyPlanStore.copy(planPath, copyPlan, staging, terrain::resolve, cancellation, ignored -> {});
            checkpoint.reached("after-staging-copy");
            copyPlan.verifyCopy(staging, true);
        }
        for (var directory : directories) {
            String copied = PrimaryLobbyFiles.treeDigest(staging.resolve(directory.name()), cancellation);
            journal = journal.directory(directory.staged(copied));
        }
        DurableFiles.forceTree(staging, cancellation);
        store.journal(journal.phase(Phase.STAGED));
        checkpoint.reached("staged");
        cancellation.check();
        return new PreparedPrimaryLobbyInstallation(resolved.selection(),
            new InstalledLobby(candidate, bundle.release(), bundle), stem);
    }

    public InstalledLobby commit(PreparedPrimaryLobbyInstallation prepared) throws IOException {
        return commit(prepared, new IoCancellation());
    }

    InstalledLobby commit(PreparedPrimaryLobbyInstallation prepared, IoCancellation cancellation) throws IOException {
        cancellation.check();
        return exclusively(owner -> {
            var journal = journal(owner);
            if (journal == null || journal.phase() != Phase.STAGED
                    || !journal.candidate().equals(prepared.candidate().receipt())) {
                throw new IOException("Primary lobby staging transaction no longer matches");
            }
            if (!Objects.equals(receipt(owner, store.installed()), journal.previous())) {
                throw new IOException("Primary lobby installed receipt changed during staging");
            }
            verifyBeforeCutover(journal, cancellation);
            Path backup = backup(journal);
            PrimaryLobbyFiles.mkdir(backup);
            probeMoves(journal);
            cancellation.check();
            journal = journal.phase(Phase.CUTOVER);
            store.journal(journal);
            checkpoint.reached("cutover");
            for (var directory : journal.directories()) {
                cancellation.check();
                String name = directory.name();
                journal = saveStep(journal, directory.step(Step.BACKUP_INTENT));
                checkpoint.reached("before-backup-" + name);
                if (directory.originalDigest() != null) PrimaryLobbyFiles.move(primary.resolve(name), backup.resolve(name));
                checkpoint.reached("after-backup-" + name);
                journal = saveStep(journal, directory.step(Step.BACKED_UP));
                cancellation.check();
                journal = saveStep(journal, directory.step(Step.INSTALL_INTENT));
                checkpoint.reached("before-install-" + name);
                PrimaryLobbyFiles.move(staging(journal).resolve(name), primary.resolve(name));
                checkpoint.reached("after-install-" + name);
                journal = saveStep(journal, directory.step(Step.INSTALLED));
            }
            for (var directory : journal.directories()) {
                requireDigest(primary.resolve(directory.name()), directory.candidateDigest(), cancellation);
            }
            cancellation.check();
            journal = journal.phase(Phase.INSTALLED);
            store.journal(journal);
            checkpoint.reached("before-receipt");
            store.installed(journal.candidate());
            checkpoint.reached("after-receipt");
            journal = journal.phase(Phase.COMMITTED);
            store.journal(journal);
            checkpoint.reached("committed");
            store.clearActive(owner, journal);
            pinReceipts(owner, journal.candidate());
            closePreparation();
            cancellation.check();
            return prepared.candidate();
        });
    }

    public InstalledLobby install(String selectedReleaseId) throws IOException {
        return commit(stage(selectedReleaseId));
    }

    public static final class IdentityException extends IOException {
        IdentityException(String message) { super(message); }
        IdentityException(String message, Throwable cause) { super(message, cause); }
    }

    public record StablePromotion(PrimaryLobbyReceipt receipt, IOException cleanupFailure) {}

    StablePromotion markStable(StableLobbyWriteIntent intent) throws IOException {
        return exclusively(owner -> {
            var current = receipt(owner, store.installed());
            var candidate = intent.candidate();
            if (store.index(owner).activeInstallationId() != null || !candidate.installation().equals(current)) {
                throw new IdentityException("Cannot mark a different primary lobby installation stable");
            }
            var prior = stable(owner);
            if (candidate.equals(prior)) {
                store.forceLastStable();
            } else {
                if (!Objects.equals(prior, intent.expected())) throw new IdentityException("Stable lobby receipt changed before promotion");
                checkpoint.reached("before-stable-receipt");
                store.lastStable(candidate);
            }
            try {
                retention.reclaim(owner, current, new IoCancellation());
                pinReceipts(owner, current);
                bundleCollection.reclaim(owner.ownerId(), retained, new IoCancellation());
                return new StablePromotion(current, null);
            } catch (IOException cleanupFailure) {
                retentionComplete = false;
                pins.unreadable(RETENTION_OWNER);
                return new StablePromotion(current, cleanupFailure);
            }
        });
    }

    Set<LobbyReleaseIdentity> retainedReleases() { return retained; }
    boolean retentionComplete() { return retentionComplete; }

    StableLobbyReceipt lastStable() throws IOException {
        return exclusively(this::stable);
    }

    private StableLobbyReceipt stable(PrimaryLobbyOwnership owner) throws IOException {
        var stable = store.lastStable();
        if (stable != null) receipt(owner, stable.installation());
        return stable;
    }

    void recover(PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        recover(owner, cancellation, true);
    }

    void recover(PrimaryLobbyOwnership owner, IoCancellation cancellation, boolean reclaim) throws IOException {
        cancellation.check();
        Journal journal = journal(owner);
        PrimaryLobbyReceipt installed = receipt(owner, store.installed());
        var lastStable = stable(owner);
        var index = store.index(owner);
        boolean installedRecognized = installed == null;
        boolean stableRecognized = lastStable == null;
        for (UUID id : index.knownInstallationIds()) {
            var progress = store.transaction(owner, id).progress();
            if (!id.equals(index.activeInstallationId()) && !progress.terminal()) {
                throw new IdentityException("Inactive primary lobby transaction is unfinished");
            }
            installedRecognized |= progress.candidate().equals(installed) || Objects.equals(progress.previous(), installed);
            stableRecognized |= lastStable != null && progress.phase() == Phase.COMMITTED
                && progress.candidate().equals(lastStable.installation());
        }
        if (!installedRecognized || !stableRecognized) {
            throw new IdentityException("Primary lobby receipt has no matching indexed transaction");
        }
        new PrimaryLobbyLegacyMetadata(root, store).recover(owner, null, cancellation);
        bundles.recover(owner.ownerId(), cancellation);
        new PrimaryLobbyAbandoned(root, store).recover(owner, cancellation);
        cancellation.check();
        if (journal != null && journal.terminal()) {
            store.clearActive(owner, journal);
        } else if (journal != null && (journal.phase() == Phase.PREPARING || journal.phase() == Phase.STAGED)) {
            if (!Objects.equals(journal.previous(), installed)) throw new IOException("Unexpected receipt before primary lobby cutover");
            verifyOriginals(journal, cancellation);
            removeProbe(journal);
            finishRollback(owner, journal);
        } else if (journal != null) {
            if (!Objects.equals(journal.previous(), installed)
                    && (!journal.candidate().equals(installed)
                        || journal.directories().stream().anyMatch(directory -> directory.step() != Step.INSTALLED))) {
                throw new IOException("Unexpected primary lobby receipt during cutover");
            }
            journal = journal.phase(Phase.ROLLING_BACK);
            store.journal(journal);
            Path discarded = transaction(journal).resolve("discarded");
            PrimaryLobbyFiles.mkdir(discarded);
            for (var directory : journal.directories()) {
                cancellation.check();
                rollbackDirectory(journal, directory, discarded, cancellation);
            }
            DurableFiles.forceDirectory(primary);
            DurableFiles.forceDirectory(staging(journal));
            DurableFiles.forceDirectory(backup(journal));
            DurableFiles.forceDirectory(discarded);
            store.installed(journal.previous());
            finishRollback(owner, journal);
            installed = journal.previous();
        }
        IOException incompleteCleanup = null;
        if (reclaim) {
            try {
                retention.reclaimInterrupted(owner, cancellation);
                if (lastStable != null) {
                    store.forceLastStable();
                    retention.reclaim(owner, lastStable.installation(), cancellation);
                }
            } catch (IOException failure) {
                incompleteCleanup = failure;
                net.methanium.veiled.Veiled.LOGGER.warn("Primary lobby cleanup is pending", failure);
            }
        }
        pinReceipts(owner, installed);
        if (reclaim && incompleteCleanup == null) {
            try {
                bundleCollection.reclaim(owner.ownerId(), retained, cancellation);
            } catch (IOException failure) {
                incompleteCleanup = failure;
                net.methanium.veiled.Veiled.LOGGER.warn("Retained lobby bundle collection is pending", failure);
            }
        }
        if (incompleteCleanup != null) {
            retentionComplete = false;
            pins.unreadable(RETENTION_OWNER);
        }
    }

    private void finishRollback(PrimaryLobbyOwnership owner, Journal journal) throws IOException {
        var rolledBack = journal.phase(Phase.ROLLED_BACK);
        store.journal(rolledBack);
        store.clearActive(owner, rolledBack);
    }

    private void rollbackDirectory(Journal journal, DirectoryProgress directory, Path discarded,
            IoCancellation cancellation) throws IOException {
        String name = directory.name();
        Path live = primary.resolve(name);
        Path staged = staging(journal).resolve(name);
        Path backup = backup(journal).resolve(name);
        Path aside = discarded.resolve(name);
        String original = directory.originalDigest();
        String candidate = directory.candidateDigest();
        String liveHash = PrimaryLobbyFiles.treeDigest(live, cancellation);
        String backupHash = PrimaryLobbyFiles.treeDigest(backup, cancellation);
        boolean stagedPresent = PrimaryLobbyFiles.exists(staged);
        boolean asidePresent = PrimaryLobbyFiles.exists(aside);
        if (stagedPresent) requireDigest(staged, candidate, cancellation);
        if (asidePresent) requireDigest(aside, candidate, cancellation);

        if (backupHash != null && (!backupHash.equals(original) || directory.step() == Step.UNTOUCHED)) {
            throw ambiguous(backup);
        }
        if (directory.step().ordinal() < Step.INSTALL_INTENT.ordinal() && (!stagedPresent || asidePresent)
                || stagedPresent && asidePresent) {
            throw ambiguous(live);
        }
        if (!stagedPresent && !asidePresent) {
            if (!Objects.equals(liveHash, candidate) || original != null && backupHash == null) throw ambiguous(live);
            PrimaryLobbyFiles.move(live, aside);
            checkpoint.reached("after-discard-" + name);
            liveHash = null;
        }
        if (backupHash != null) {
            if (liveHash != null) throw ambiguous(live);
            PrimaryLobbyFiles.move(backup, live);
            checkpoint.reached("after-restore-" + name);
        } else if (!Objects.equals(liveHash, original)) {
            throw ambiguous(live);
        }
    }

    private void verifyOriginals(Journal journal, IoCancellation cancellation) throws IOException {
        for (var directory : journal.directories()) {
            requireDigest(primary.resolve(directory.name()), directory.originalDigest(), cancellation);
            requireDigest(backup(journal).resolve(directory.name()), null, cancellation);
        }
    }

    private void verifyBeforeCutover(Journal journal, IoCancellation cancellation) throws IOException {
        verifyOriginals(journal, cancellation);
        for (var directory : journal.directories()) {
            requireDigest(staging(journal).resolve(directory.name()), directory.candidateDigest(), cancellation);
        }
    }

    private void probeMoves(Journal journal) throws IOException {
        Path origin = transaction(journal).resolve("move-probe");
        Path target = probe(journal);
        if (PrimaryLobbyFiles.exists(origin) || PrimaryLobbyFiles.exists(target)) throw ambiguous(target);
        var fileStore = Files.getFileStore(primary);
        if (!fileStore.equals(Files.getFileStore(staging(journal)))
                || !fileStore.equals(Files.getFileStore(backup(journal)))) {
            throw new IOException("Primary lobby cutover requires a shared filesystem");
        }
        for (String name : DIRECTORIES) {
            Path live = primary.resolve(name);
            if (PrimaryLobbyFiles.exists(live) && !fileStore.equals(Files.getFileStore(live))) {
                throw new IOException("Primary lobby directory is mounted on another filesystem: " + live);
            }
        }
        PrimaryLobbyFiles.mkdir(origin);
        checkpoint.reached("atomic-move-probe");
        PrimaryLobbyFiles.move(origin, target);
        PrimaryLobbyFiles.move(target, origin);
        Files.delete(origin);
        DurableFiles.forceDirectory(origin.getParent());
    }

    private void removeProbe(Journal journal) throws IOException {
        Path target = probe(journal);
        if (PrimaryLobbyFiles.exists(target)) {
            PrimaryLobbyFiles.checkDirectories(target);
            Files.delete(target);
            DurableFiles.forceDirectory(primary);
        }
    }

    private Path probe(Journal journal) {
        return primary.resolve(".veiled-lobby-move-probe-" + journal.id());
    }

    private Journal saveStep(Journal journal, DirectoryProgress directory) throws IOException {
        var next = journal.directory(directory);
        store.journal(next);
        return next;
    }

    private Path transaction(Journal journal) {
        return root.resolve("transactions").resolve(journal.id().toString());
    }

    private Path staging(Journal journal) {
        return transaction(journal).resolve("staging");
    }

    private Path backup(Journal journal) {
        return journal.previous() == null ? root.resolve("migration-original") : transaction(journal).resolve("backup");
    }

    private Journal journal(PrimaryLobbyOwnership owner) throws IOException {
        var journal = store.journal();
        if (journal != null) receipt(owner, journal.candidate());
        return journal;
    }

    private PrimaryLobbyReceipt receipt(PrimaryLobbyOwnership owner, PrimaryLobbyReceipt receipt) throws IOException {
        if (receipt != null && !owner.ownerId().equals(receipt.saveOwnerId())) {
            throw new IdentityException("Primary lobby metadata belongs to a different save owner");
        }
        return receipt;
    }

    private void pinReceipts(PrimaryLobbyOwnership owner, PrimaryLobbyReceipt installed) throws IOException {
        var roots = new HashSet<LobbyReleaseIdentity>();
        retain(roots, installed);
        var stable = stable(owner);
        retain(roots, stable == null ? receipt(owner, store.lastReady()) : stable.installation());
        for (UUID id : store.index(owner).knownInstallationIds()) {
            var record = store.transaction(owner, id);
            if (record.cleanupState() != PrimaryLobbyTransactionRecord.CleanupState.CLEANUP_COMPLETE) {
                retain(roots, record.progress().candidate());
                retain(roots, record.progress().previous());
            }
        }
        var artifacts = new HashSet<SpatialArtifactPins.ArtifactKey>();
        for (var root : roots) artifacts.add(new SpatialArtifactPins.ArtifactKey(root.templateId(), root.artifactRevision()));
        pins.retain(RETENTION_OWNER, artifacts, true);
        retained = Set.copyOf(roots);
        retentionComplete = true;
    }

    private static void retain(Set<LobbyReleaseIdentity> roots, PrimaryLobbyReceipt receipt) {
        if (receipt != null) roots.add(receipt.identity());
    }

    @Override
    public synchronized void close() {
        closePreparation();
        pins.retain(RETENTION_OWNER, Set.of(), true);
        retained = Set.of();
        retentionComplete = false;
    }

    private void closePreparation() {
        if (preparation == null) return;

        preparation.claim().close();
        preparation = null;
    }

    private synchronized <T> T exclusively(Operation<T> operation) throws IOException {
        Path lockPath = root.resolve("installer.lock");
        PrimaryLobbyOwnership.require(primary);
        if (PrimaryLobbyFiles.exists(lockPath)) PrimaryLobbyFiles.checkFile(lockPath);
        try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Primary lobby installer is already active");
            var owner = PrimaryLobbyOwnership.require(primary);
            if (owner.enrollment() != PrimaryLobbyOwnership.Enrollment.ENROLLED) {
                throw new IdentityException("Primary lobby save is decommissioned");
            }
            return operation.run(store.migrate(owner));
        } catch (OverlappingFileLockException failure) {
            throw new IOException("Primary lobby installer is already active", failure);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException failure) {
            retentionComplete = false;
            pins.unreadable();
            throw failure;
        }
    }

    private static void requireDigest(Path path, String expected, IoCancellation cancellation) throws IOException {
        if (!Objects.equals(PrimaryLobbyFiles.treeDigest(path, cancellation), expected)) throw ambiguous(path);
    }

    private static IOException ambiguous(Path path) {
        return new IOException("Unexpected primary lobby transaction contents; inspect before restarting: " + path);
    }
}
