package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.channels.OverlappingFileLockException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.bootstrap.PrimaryLobbyJournalStore.Journal;
import net.minecraft.world.level.Level;
import net.minecraft.world.level.dimension.DimensionType;
import net.minecraft.world.level.storage.LevelResource;

public final class PrimaryLobbyOfflineTool {
    private PrimaryLobbyOfflineTool() {}

    record Inspection(String digest, List<PrimaryLobbyOfflineRestore.Change> changes, List<String> lines) {
        String reviewDigest(String action) {
            return PrimaryLobbyFiles.digest((action + "\n" + digest).getBytes(StandardCharsets.UTF_8));
        }
    }

    public static void main(String[] args) throws IOException {
        if (args.length < 2 || args.length > 3) {
            throw new IllegalArgumentException("Pass a command, the stopped save path, and optionally its reviewed plan digest");
        }
        net.minecraft.SharedConstants.tryDetectVersion();
        net.minecraft.server.Bootstrap.bootStrap();
        Path save = Path.of(args[1]).toAbsolutePath().normalize();
        Path primary = DimensionType.getStorageFolder(Level.OVERWORLD, save);
        execute(args[0], save, primary, args.length == 3 ? args[2] : null);
    }

    static void execute(String action, Path save, Path primary, String reviewedDigest) throws IOException {
        if (!List.of("inspect", "verify", "decommission-keep-current", "restore-migration-original",
                "inspect-abandoned", "quarantine-abandoned").contains(action)) {
            throw new IllegalArgumentException("Unknown stopped-save lobby command " + action);
        }
        Path root = PrimaryLobbyOwnership.directory(primary);
        if (!primary.toAbsolutePath().normalize().startsWith(save.toAbsolutePath().normalize())) {
            throw new IOException("Primary dimension is outside the stopped save");
        }
        PrimaryLobbyOwnership.require(primary);
        Path sessionLock = save.resolve(LevelResource.LOCK_FILE.id());
        Path installerLock = root.resolve("installer.lock");
        try (var session = lockFile(sessionLock); var saveLock = session.tryLock()) {
            if (saveLock == null) throw new IOException("Primary save is open " + save);
            try (var installer = lockFile(installerLock); var deploymentLock = installer.tryLock()) {
                if (deploymentLock == null) throw new IOException("Primary installer is active " + root);
                executeLocked(action, primary, root, reviewedDigest);
            }
        } catch (OverlappingFileLockException failure) {
            throw new IOException("Primary save or installer is open " + save, failure);
        }
    }

    private static void executeLocked(String action, Path primary, Path root, String reviewedDigest) throws IOException {
        var store = new PrimaryLobbyJournalStore(root);
        var owner = PrimaryLobbyOwnership.require(primary);
        Path marker = PrimaryLobbyOfflineRestore.marker(root);
        boolean restoring = action.equals("restore-migration-original");
        if (PrimaryLobbyFiles.exists(marker) && owner.enrollment() == PrimaryLobbyOwnership.Enrollment.ENROLLED) {
            var intent = PrimaryLobbyJournalStore.read(marker, PrimaryLobbyOfflineRestore.Intent.class);
            if (!intent.ownerId().equals(owner.ownerId())) throw new IOException("Foreign original terrain restore intent");
            if (action.equals("inspect") || action.equals("verify")) {
                System.out.println("Original terrain restore is pending: " + intent);
                return;
            }
            if (!restoring || !intent.reviewedDigest().equals(reviewedDigest)) {
                throw new IOException("Resume original terrain restore using plan digest " + intent.reviewedDigest());
            }
            PrimaryLobbyOfflineRestore.execute(primary, owner, intent);
            return;
        }
        if (action.equals("inspect-abandoned") || action.equals("quarantine-abandoned")) {
            abandon(action, primary, root, store, owner, reviewedDigest);
            return;
        }
        boolean verify = action.equals("verify");
        var plan = inspect(primary, root, store, owner, verify);
        if (action.equals("inspect") || action.equals("verify")) {
            plan.lines().forEach(System.out::println);
            return;
        }
        if (reviewedDigest == null) {
            if (restoring && plan.changes().isEmpty()) throw new IOException("Missing verifiable first-install terrain descriptor");
            plan.lines().forEach(System.out::println);
            System.out.println("Reviewed plan digest for " + action + ": " + plan.reviewDigest(action));
            return;
        }
        if (owner.enrollment() != PrimaryLobbyOwnership.Enrollment.ENROLLED) throw new IOException("Save already decommissioned");
        if (!plan.reviewDigest(action).equals(reviewedDigest)) throw new IOException("Stopped-save plan is stale");
        if (restoring && plan.changes().isEmpty()) throw new IOException("Missing verifiable first-install terrain descriptor");

        var indexed = recoverInstallation(primary, store, owner, new IoCancellation(), false);
        if (!restoring) {
            PrimaryLobbyJournalStore.write(root.resolve("owner.json"), PrimaryLobbyOwnership.class, indexed.decommissioned());
            return;
        }
        for (var change : plan.changes()) {
            PrimaryLobbyOfflineRestore.require(primary.resolve(change.directory()), change.currentDigest());
        }
        var restore = new PrimaryLobbyOfflineRestore.Intent(owner.ownerId(), UUID.randomUUID(), reviewedDigest, plan.changes());
        PrimaryLobbyJournalStore.write(marker, PrimaryLobbyOfflineRestore.Intent.class, restore);
        PrimaryLobbyOfflineRestore.execute(primary, indexed, restore);
    }

    private static void abandon(String action, Path primary, Path root, PrimaryLobbyJournalStore store,
            PrimaryLobbyOwnership owner, String reviewedDigest) throws IOException {
        if (owner.enrollment() != PrimaryLobbyOwnership.Enrollment.ENROLLED) throw new IOException("Save already decommissioned");

        var cancellation = new IoCancellation();
        var metadata = new PrimaryLobbyLegacyMetadata(root, store);
        if (action.equals("quarantine-abandoned") && reviewedDigest != null
                && reviewedDigest.startsWith(PrimaryLobbyLegacyMetadata.REVIEW_PREFIX)) {
            if (owner.indexId() == null) throw new IOException("Legacy lobby metadata review is stale. Run inspect-abandoned.");
            System.out.println("Archived legacy lobby metadata at " + metadata.quarantine(owner, reviewedDigest, cancellation));
            return;
        }

        var indexed = recoverInstallation(primary, store, owner, cancellation, true);
        var abandoned = new PrimaryLobbyAbandoned(root, store);
        var plans = abandoned.inspect(indexed, cancellation);
        if (action.equals("inspect-abandoned")) {
            var index = store.index(indexed);
            System.out.println("Deployment index has " + index.knownInstallationIds().size() + " installations at revision " + index.revision());
            for (var plan : plans) {
                System.out.println("Installation " + plan.installation() + " review digest " + plan.digest());
                plan.payloads().forEach(payload -> System.out.println("  " + payload.name() + " " + payload.digest()));
            }
            for (var plan : metadata.inspect(index, cancellation)) {
                var evidence = plan.evidence();
                System.out.println("Legacy metadata " + evidence.basename() + " (" + evidence.length() + " bytes, SHA-256 "
                    + evidence.sha256() + ") review digest " + plan.reviewDigest());
            }
            return;
        }
        var plan = plans.stream().filter(candidate -> candidate.digest().equals(reviewedDigest)).findFirst()
            .orElseThrow(() -> new IOException("Stopped-save reclamation plan is missing or stale. Run inspect-abandoned."));
        abandoned.quarantine(indexed, plan, cancellation);
    }

    private static PrimaryLobbyOwnership recoverInstallation(Path primary, PrimaryLobbyJournalStore store,
            PrimaryLobbyOwnership owner, IoCancellation cancellation, boolean reclaim) throws IOException {
        var indexed = store.migrate(owner);
        var paths = net.methanium.veiled.server.assembly.ServerStorageServices.standalonePaths(Path.of(""));
        var pins = new SpatialArtifactPins();
        var releases = PrimaryLobbyBootstrap.deploymentReleases(paths, pins);
        try (var installer = new PrimaryLobbyInstaller(primary, releases, paths.worldRoot(), pins)) {
            installer.recover(indexed, cancellation, reclaim);
        }
        return indexed;
    }

    static Inspection inspect(Path primary, Path root, PrimaryLobbyJournalStore store, PrimaryLobbyOwnership owner,
            boolean verify) throws IOException {
        var lines = new ArrayList<String>();
        var evidence = new ArrayList<String>();
        var known = new HashSet<String>();
        PrimaryLobbyReceipt installed = store.installed();
        PrimaryLobbyReceipt legacy = store.lastReady();
        var stable = store.lastStable();
        for (var receipt : new PrimaryLobbyReceipt[] {installed, legacy, stable == null ? null : stable.installation()}) {
            if (receipt == null) continue;
            if (!receipt.saveOwnerId().equals(owner.ownerId())) throw new IOException("Foreign primary lobby receipt");
            if (verify) {
                var bundles = new RetainedLobbyBundleStore(root, root, new SpatialArtifactPins(), name -> {});
                try (var lease = bundles.open(owner.ownerId(), receipt.identity(), new IoCancellation())) {
                    lease.bundle().verifyForInstallation(new IoCancellation());
                }
            }
        }
        lines.add("Owner: " + owner);
        lines.add("Installed: " + installed);
        lines.add("Last stable: " + stable);
        lines.add("Legacy ready: " + legacy);
        var properties = net.methanium.veiled.server.assembly.ServerStorageServices.standalonePaths(Path.of("")).worldConfigPath();
        try {
            var selection = new net.methanium.veiled.server.lobby.selection.LobbySelectionStore(properties).readConfig();
            lines.add("Selected: " + selection.release() + " (" + (selection.selectionDocument().isPresent()
                ? properties.resolveSibling("lobby-selection.json") : properties) + ")");
        } catch (IOException failure) {
            lines.add("Selection unreadable: " + failure.getMessage());
        }
        Journal first = null;
        if (owner.indexId() == null) {
            var journal = store.legacyJournal();
            lines.add("Legacy journal: " + journal);
            if (originalWorld(journal)) first = journal;
            if (journal != null) known.add(journal.id().toString());
        } else {
            var index = store.index(owner);
            lines.add("Deployment index: " + index);
            for (var id : index.knownInstallationIds()) {
                var record = store.transaction(owner, id);
                known.add(id.toString());
                lines.add("Transaction: " + record);
                if (originalWorld(record.progress())) first = record.progress();
            }
            Path history = root.resolve("history");
            PrimaryLobbyFiles.checkDirectories(history);
            if (PrimaryLobbyFiles.exists(history)) {
                try (var paths = Files.list(history)) {
                    for (Path path : paths.sorted().toList()) {
                        var record = PrimaryLobbyJournalStore.read(path, PrimaryLobbyTransactionRecord.class);
                        if (!record.saveOwnerId().equals(owner.ownerId())
                                || !path.getFileName().toString().equals(record.progress().id() + ".json")) {
                            throw new IOException("Foreign deployment history " + path);
                        }
                        known.add(record.progress().id().toString());
                        if (originalWorld(record.progress())) first = record.progress();
                    }
                }
            }
        }
        Path transactions = root.resolve("transactions");
        PrimaryLobbyFiles.checkDirectories(transactions);
        if (PrimaryLobbyFiles.exists(transactions)) {
            try (var entries = Files.list(transactions)) {
                entries.map(path -> path.getFileName().toString()).filter(name -> !known.contains(name)).sorted()
                    .forEach(name -> lines.add("Unclassified transaction data: " + name));
            }
        }
        evidence.addAll(lines);
        if (first != null) evidence.add(first.toString());
        var changes = new ArrayList<PrimaryLobbyOfflineRestore.Change>();
        boolean originalVerified = first != null;
        for (String name : PrimaryLobbyJournalStore.DIRECTORIES) {
            String current = PrimaryLobbyFiles.treeDigest(primary.resolve(name));
            String original = PrimaryLobbyFiles.treeDigest(root.resolve("migration-original").resolve(name));
            evidence.add(name + "=" + current + ":" + original);
            if (first != null) {
                var expected = first.directories().stream().filter(directory -> name.equals(directory.name())).findFirst().orElseThrow();
                if (!Objects.equals(expected.originalDigest(), original)) {
                    if (verify) throw new IOException("Original terrain backup failed verification: " + name);
                    originalVerified = false;
                    lines.add("Original terrain does not match the installation descriptor: " + name);
                }
                changes.add(new PrimaryLobbyOfflineRestore.Change(name, current, original));
            }
        }
        if (first == null) lines.add("Original terrain restore is unavailable. The first installation descriptor is missing.");
        else if (originalVerified) lines.add("Original terrain restore: " + changes);
        lines.add("Terrain restore covers region, entities and poi. The save metadata and player data are preserved.");
        return new Inspection(PrimaryLobbyFiles.digest(String.join("\n", evidence).getBytes(StandardCharsets.UTF_8)),
            originalVerified ? List.copyOf(changes) : List.of(), List.copyOf(lines));
    }

    private static boolean originalWorld(Journal journal) {
        return journal != null && journal.previous() == null && journal.phase() == PrimaryLobbyJournalStore.Phase.COMMITTED;
    }

    private static FileChannel lockFile(Path path) throws IOException {
        if (PrimaryLobbyFiles.exists(path)) PrimaryLobbyFiles.checkFile(path);
        return FileChannel.open(path, StandardOpenOption.CREATE, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS);
    }
}
