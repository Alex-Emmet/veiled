package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.runtime.DimensionSnapshotCopier;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseStore;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.Objects;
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

    private final Path primary, worldRoot, root, bundles;
    private final LobbyReleaseStore releases;
    private final SpatialArtifactPins pins;
    private final PrimaryLobbyJournalStore store;
    private final Checkpoint checkpoint;
    private final Set<LobbyReleaseIdentity> retained = new HashSet<>();
    private final ArrayList<AutoCloseable> receiptPins = new ArrayList<>();

    public PrimaryLobbyInstaller(Path primaryDimension, LobbyReleaseStore releases, Path worldRoot, SpatialArtifactPins pins) {
        this(primaryDimension, releases, worldRoot, pins, name -> {});
    }

    PrimaryLobbyInstaller(Path primaryDimension, LobbyReleaseStore releases, Path worldRoot, SpatialArtifactPins pins,
            Checkpoint checkpoint) {
        this.primary = primaryDimension.toAbsolutePath().normalize();
        this.worldRoot = worldRoot.toAbsolutePath().normalize();
        this.root = PrimaryLobbyOwnership.directory(primary);
        this.bundles = root.resolve("bundles");
        this.releases = releases;
        this.store = new PrimaryLobbyJournalStore(root);
        this.pins = pins;
        this.checkpoint = checkpoint;
    }

    public void recover() throws IOException {
        recover(new IoCancellation());
    }

    void recover(IoCancellation cancellation) throws IOException {
        cancellation.check();
        if (!PrimaryLobbyOwnership.isEnrolled(primary)) return;
        exclusively(owner -> {
            recover(owner, cancellation);
            return null;
        });
    }

    public PreparedPrimaryLobbyInstallation stage(String selectedReleaseId) throws IOException {
        return stage(selectedReleaseId, new IoCancellation());
    }

    PreparedPrimaryLobbyInstallation stage(String selectedReleaseId, IoCancellation cancellation) throws IOException {
        cancellation.check();
        return exclusively(owner -> {
            recover(owner, cancellation);
            cancellation.check();
            if (primary.startsWith(worldRoot) || worldRoot.startsWith(primary)) {
                throw new IOException("Primary lobby source and save overlap");
            }
            var previous = receipt(owner, store.installed());
            var bundle = selectBundle(selectedReleaseId, previous, owner, cancellation);
            var identity = bundle.identity();
            var candidate = new PrimaryLobbyReceipt(owner.ownerId(), UUID.randomUUID(), identity,
                PrimaryLobbyReceipt.DIMENSION, identity.releaseManifestSha256());
            var map = bundle.release().definition();
            var variant = bundle.templates().matchVariants().require(map.worldTemplateId(), map.artifactRevision());
            var directories = new ArrayList<DirectoryProgress>();
            for (String name : DIRECTORIES) {
                directories.add(new DirectoryProgress(name, PrimaryLobbyFiles.treeDigest(primary.resolve(name), cancellation),
                    null, Step.UNTOUCHED));
            }
            var journal = new Journal(candidate, previous, Phase.PREPARING, directories);
            cancellation.check();
            store.journal(journal);
            checkpoint.reached("preparing");
            cancellation.check();
            Path staging = staging(journal);
            PrimaryLobbyFiles.mkdir(staging);
            try (var ignored = bundle.retain()) {
                new DimensionSnapshotCopier().copyDimension(variant.dimension(), staging, cancellation::requested);
            } catch (IOException | RuntimeException failure) {
                throw failure;
            } catch (Exception failure) {
                throw new IOException("Could not release primary lobby source", failure);
            }
            for (var directory : directories) {
                Path source = variant.dimension().resolve(directory.name());
                Path copy = staging.resolve(directory.name());
                String expected = PrimaryLobbyFiles.treeDigest(source, cancellation);
                if (expected == null) {
                    PrimaryLobbyFiles.mkdir(copy);
                    try (var files = Files.list(copy)) {
                        if (files.findAny().isPresent()) throw new IOException("Expected empty staged directory " + copy);
                    }
                }
                String actual = PrimaryLobbyFiles.treeDigest(copy, cancellation);
                if (expected != null && !expected.equals(actual)) {
                    throw new IOException("Staged primary lobby snapshot mismatch " + copy);
                }
                journal = journal.directory(directory.staged(actual));
            }
            DurableFiles.forceTree(staging, cancellation);
            store.journal(journal.phase(Phase.STAGED));
            checkpoint.reached("staged");
            cancellation.check();
            return new PreparedPrimaryLobbyInstallation(selectedReleaseId,
                new InstalledLobby(candidate, bundle.release(), bundle), variant.stemSourceId());
        });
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
            store.journal(journal.phase(Phase.COMMITTED));
            checkpoint.reached("committed");
            if (!journal.candidate().equals(store.installed())) throw new IOException("Primary lobby commit receipt mismatch");
            pinReceipts(owner, journal.candidate());
            cancellation.check();
            return prepared.candidate();
        });
    }

    public InstalledLobby install(String selectedReleaseId) throws IOException {
        return commit(stage(selectedReleaseId));
    }

    public void markReady(InstalledLobby installed) throws IOException {
        exclusively(owner -> {
            var journal = journal(owner);
            var receipt = receipt(owner, store.installed());
            if (journal == null || journal.phase() != Phase.COMMITTED
                    || !journal.candidate().equals(receipt) || !installed.receipt().equals(receipt)) {
                throw new IOException("Cannot mark a different primary lobby installation ready");
            }
            store.lastReady(receipt);
            pinReceipts(owner, receipt);
            cleanupCommitted(journal, receipt);
            return null;
        });
    }

    private void recover(PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Journal journal = journal(owner);
        PrimaryLobbyReceipt installed = receipt(owner, store.installed());
        VerifiedLobbyBundle.clearStaging(bundles);
        cancellation.check();
        if (journal == null) {
            if (installed != null) throw new IOException("Primary lobby receipt has no transaction journal");
        } else if (journal.phase() == Phase.COMMITTED) {
            if (!journal.candidate().equals(installed)) throw new IOException("Committed primary lobby receipt mismatch");
            PrimaryLobbyReceipt ready;
            try {
                ready = receipt(owner, store.lastReady());
                if (journal.candidate().equals(ready)) store.forceLastReady();
            } catch (IOException failure) {
                pins.unreadable();
                ready = null;
            }
            cleanupCommitted(journal, ready);
        } else if (journal.phase() == Phase.ROLLED_BACK) {
            if (!Objects.equals(journal.previous(), installed)) throw new IOException("Rolled back primary lobby receipt mismatch");
            cleanTransaction(journal);
        } else if (journal.phase() == Phase.PREPARING || journal.phase() == Phase.STAGED) {
            if (!Objects.equals(journal.previous(), installed)) throw new IOException("Unexpected receipt before primary lobby cutover");
            verifyOriginals(journal, cancellation);
            removeProbe(journal);
            store.journal(journal.phase(Phase.ROLLED_BACK));
            cleanTransaction(journal);
        } else {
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
            store.journal(journal.phase(Phase.ROLLED_BACK));
            cleanTransaction(journal);
            installed = journal.previous();
        }
        pinReceipts(owner, installed);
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

    private VerifiedLobbyBundle selectBundle(String selected, PrimaryLobbyReceipt previous,
            PrimaryLobbyOwnership owner, IoCancellation cancellation) throws IOException {
        try {
            var manifest = releases.readManifest(selected, cancellation);
            var release = LobbyReleaseStore.decodeManifest(selected, manifest);
            var map = release.definition();
            try (var ignored = pins.pin(map.worldTemplateId(), map.artifactRevision())) {
                releases.verify(release, cancellation);
                return VerifiedLobbyBundle.build(bundles, worldRoot, manifest, release, pins, cancellation);
            }
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (Exception unavailable) {
            cancellation.check();
            var candidates = new java.util.LinkedHashSet<PrimaryLobbyReceipt>();
            if (previous != null) candidates.add(previous);
            try {
                var ready = receipt(owner, store.lastReady());
                if (ready != null) candidates.add(ready);
            } catch (IOException failure) {
                pins.unreadable();
                unavailable.addSuppressed(failure);
            }
            for (var candidate : candidates) {
                cancellation.check();
                try {
                    var retainedBundle = VerifiedLobbyBundle.open(bundles.resolve(candidate.verifiedBundleId()), candidate.identity(), pins, cancellation);
                    net.methanium.veiled.Veiled.LOGGER.warn(
                        "Selected lobby release {} could not be verified; reinstalling {} with retained bundle {}",
                        selected, candidate.identity().releaseId(), candidate.verifiedBundleId(), unavailable);
                    return retainedBundle;
                } catch (CancellationException cancelled) {
                    throw cancelled;
                } catch (IOException | RuntimeException retainedFailure) {
                    unavailable.addSuppressed(retainedFailure);
                }
            }
            throw new IOException("No verified primary lobby bundle is available for selection " + selected, unavailable);
        }
    }

    private void cleanupCommitted(Journal journal, PrimaryLobbyReceipt ready) throws IOException {
        if (journal.candidate().equals(ready)) {
            checkpoint.reached("cleanup-ready-backup");
            cleanTransaction(journal);
        }
    }

    private void cleanTransaction(Journal journal) throws IOException {
        Path path = transaction(journal);
        PrimaryLobbyFiles.checkDirectories(path);
        if (PrimaryLobbyFiles.exists(path)) {
            FileTreeOps.deleteTree(path);
            DurableFiles.forceDirectory(path.getParent());
        }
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
            throw new IOException("Primary lobby metadata belongs to a different save owner");
        }
        return receipt;
    }

    private void pinReceipts(PrimaryLobbyOwnership owner, PrimaryLobbyReceipt installed) {
        pin(installed);
        try {
            pin(receipt(owner, store.lastReady()));
        } catch (IOException failure) {
            pins.unreadable();
            net.methanium.veiled.Veiled.LOGGER.error("Primary lobby last-ready receipt is unreadable; artifact pruning is blocked", failure);
        }
    }

    private void pin(PrimaryLobbyReceipt receipt) {
        if (receipt != null && retained.add(receipt.identity())) {
            var identity = receipt.identity();
            receiptPins.add(pins.pin(identity.templateId(), identity.artifactRevision()));
        }
    }

    @Override
    public synchronized void close() {
        try {
            for (var pin : receiptPins) pin.close();
        } catch (Exception failure) {
            throw new IllegalStateException("Could not release primary lobby receipt retention", failure);
        } finally {
            receiptPins.clear();
            retained.clear();
        }
    }

    private synchronized <T> T exclusively(Operation<T> operation) throws IOException {
        var owner = PrimaryLobbyOwnership.require(primary);
        Path lockPath = root.resolve("installer.lock");
        if (PrimaryLobbyFiles.exists(lockPath)) PrimaryLobbyFiles.checkFile(lockPath);
        try (var channel = FileChannel.open(lockPath, StandardOpenOption.CREATE, StandardOpenOption.WRITE,
                LinkOption.NOFOLLOW_LINKS); var lock = channel.tryLock()) {
            if (lock == null) throw new IOException("Primary lobby installer is already active");
            return operation.run(owner);
        } catch (OverlappingFileLockException failure) {
            throw new IOException("Primary lobby installer is already active", failure);
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (IOException | RuntimeException failure) {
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
