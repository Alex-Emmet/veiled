package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

final class LobbyCopyPlanStore {
    private static final int ENTRIES_PER_PAGE = 512;
    private static final int MAX_PAGES = 4_096;

    record Page(List<String> directories, List<LobbyCopyPlan.File> files) {
        Page {
            directories = List.copyOf(directories);
            files = List.copyOf(files);
            if ((long) directories.size() + files.size() > ENTRIES_PER_PAGE || directories.isEmpty() == files.isEmpty()) {
                throw new IllegalArgumentException("Invalid lobby copy inventory page");
            }
        }
    }

    record Descriptor(UUID owner, UUID operation, LobbyReleaseIdentity identity, List<String> pageDigests) {
        Descriptor {
            requireIdentity(owner, operation, identity);
            pageDigests = List.copyOf(pageDigests);
            if (pageDigests.isEmpty() || pageDigests.size() > MAX_PAGES) {
                throw new IllegalArgumentException("Invalid lobby copy inventory page count");
            }
            pageDigests.forEach(PackagePaths::requireHash);
        }
    }

    record Root(UUID owner, UUID operation, LobbyReleaseIdentity identity, long pages, String firstDigest) {
        Root {
            requireIdentity(owner, operation, identity);
            if (pages <= 0) throw new IllegalArgumentException("Invalid lobby copy page count");
            PackagePaths.requireHash(firstDigest);
        }
    }

    record LinkedPage(long ordinal, Page entries, String nextDigest) {
        LinkedPage {
            if (ordinal < 0 || entries == null) throw new IllegalArgumentException("Invalid lobby copy page");
            if (nextDigest != null) PackagePaths.requireHash(nextDigest);
        }
    }

    private LobbyCopyPlanStore() {}

    private static void requireIdentity(UUID owner, UUID operation, LobbyReleaseIdentity identity) {
        Objects.requireNonNull(owner);
        Objects.requireNonNull(operation);
        Objects.requireNonNull(identity);
    }

    static void write(Path path, LobbyCopyInventory plan, IoCancellation cancellation) throws IOException {
        Path pages = pageDirectory(path);
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS) || !Files.notExists(pages, LinkOption.NOFOLLOW_LINKS)) {
            throw new PrimaryLobbyInstaller.IdentityException("Lobby copy inventory already exists: " + path);
        }
        PrimaryLobbyFiles.mkdir(pages);
        Path spool = Files.createTempDirectory("veiled-lobby-copy-");
        try {
            Path unlinked = Files.createDirectory(spool.resolve("inventory-plan-pages"));
            long total = spoolPages(unlinked, plan, cancellation);
            String nextDigest = null;
            for (long ordinal = total - 1; ordinal >= 0; ordinal--) {
                cancellation.check();
                var page = PrimaryLobbyJournalStore.read(unlinked.resolve(ordinal + ".json"), Page.class);
                Path file = pages.resolve(ordinal + ".page.json");
                PrimaryLobbyJournalStore.write(file, LinkedPage.class, new LinkedPage(ordinal, page, nextDigest));
                nextDigest = LobbyCopyPlan.digest(file, cancellation);
            }
            cancellation.check();
            PrimaryLobbyJournalStore.write(path, Root.class,
                new Root(plan.saveOwnerId(), plan.operationId(), plan.identity(), total, nextDigest));
        } finally {
            FileTreeOps.deleteTree(spool);
        }
    }

    private static long spoolPages(Path directory, LobbyCopyInventory plan, IoCancellation cancellation) throws IOException {
        long ordinal = 0;
        try (var rows = plan.rows()) {
            for (List<String> names; !(names = batch(rows::nextDirectory, cancellation)).isEmpty();) {
                PrimaryLobbyJournalStore.write(directory.resolve(ordinal + ".json"), Page.class, new Page(names, List.of()));
                ordinal = Math.incrementExact(ordinal);
            }
            for (List<LobbyCopyPlan.File> files; !(files = batch(rows::nextFile, cancellation)).isEmpty();) {
                PrimaryLobbyJournalStore.write(directory.resolve(ordinal + ".json"), Page.class, new Page(List.of(), files));
                ordinal = Math.incrementExact(ordinal);
            }
        }
        return ordinal;
    }

    @FunctionalInterface
    private interface Next<T> {
        T get() throws IOException;
    }

    private static <T> List<T> batch(Next<T> source, IoCancellation cancellation) throws IOException {
        var batch = new ArrayList<T>();
        while (batch.size() < ENTRIES_PER_PAGE) {
            cancellation.check();
            T next = source.get();
            if (next == null) break;
            batch.add(next);
        }
        return batch;
    }

    static Cursor open(Path path, LobbyCopyInventory expected, IoCancellation cancellation) throws IOException {
        String kind = PrimaryLobbyJournalStore.storedDocumentType(path);
        Root root = null;
        Descriptor legacy = null;
        if ("primary-lobby-copy-root".equals(kind)) root = PrimaryLobbyJournalStore.read(path, Root.class);
        else legacy = PrimaryLobbyJournalStore.read(path, Descriptor.class);
        UUID owner = root == null ? legacy.owner() : root.owner();
        UUID operation = root == null ? legacy.operation() : root.operation();
        LobbyReleaseIdentity identity = root == null ? legacy.identity() : root.identity();
        if (!owner.equals(expected.saveOwnerId()) || !operation.equals(expected.operationId()) || !identity.equals(expected.identity())) {
            throw new PrimaryLobbyInstaller.IdentityException("Foreign lobby copy inventory: " + path);
        }
        return new Cursor(pageDirectory(path), root, legacy, expected, cancellation);
    }

    static final class Cursor implements AutoCloseable {
        private final Path pages;
        private final Root root;
        private final Descriptor legacy;
        private final LobbyCopyInventory.Rows expected;
        private final IoCancellation cancellation;
        private final long total;
        private long ordinal;
        private String digest;
        private String lastPageDigest;
        private boolean filesStarted;
        private boolean closed;

        private Cursor(Path pages, Root root, Descriptor legacy, LobbyCopyInventory inventory, IoCancellation cancellation) throws IOException {
            this.pages = pages;
            this.root = root;
            this.legacy = legacy;
            this.cancellation = cancellation;
            total = root == null ? legacy.pageDigests().size() : root.pages();
            digest = root == null ? null : root.firstDigest();
            PrimaryLobbyFiles.checkDirectories(pages);
            long found = 0;
            try (var entries = Files.newDirectoryStream(pages)) {
                for (Path file : entries) {
                    cancellation.check();
                    String name = file.getFileName().toString();
                    Long index = ordinal(name, root == null ? ".json" : ".page.json");
                    if (index == null || index >= total || ++found > total)
                        throw new PrimaryLobbyInstaller.IdentityException("Unexpected lobby copy inventory page: " + file);
                }
            }
            if (found != total) throw new PrimaryLobbyInstaller.IdentityException("Incomplete lobby copy inventory: " + pages);
            expected = inventory.rows();
        }

        Page next() throws IOException {
            cancellation.check();
            if (closed) throw new IllegalStateException("Lobby copy inventory cursor is closed");
            if (ordinal == total) {
                if (expected.nextDirectory() != null || expected.nextFile() != null)
                    throw new PrimaryLobbyInstaller.IdentityException("Incomplete sealed lobby copy inventory: " + pages);
                return null;
            }

            Path file = pages.resolve(ordinal + (root == null ? ".json" : ".page.json"));
            String hash = root == null ? legacy.pageDigests().get(Math.toIntExact(ordinal)) : digest;
            Page page;
            if (root == null) {
                page = PrimaryLobbyJournalStore.readVerified(file, Page.class, hash);
            } else {
                var linked = PrimaryLobbyJournalStore.readVerified(file, LinkedPage.class, hash);
                if (linked.ordinal() != ordinal || (linked.nextDigest() == null) != (ordinal == total - 1)) {
                    throw new PrimaryLobbyInstaller.IdentityException("Lobby copy inventory page order differs from its root: " + file);
                }
                digest = linked.nextDigest();
                page = linked.entries();
            }
            if (!page.files().isEmpty() && !filesStarted) {
                if (expected.nextDirectory() != null) throw mismatch(file);
                filesStarted = true;
            }
            if (filesStarted && !page.directories().isEmpty() || !matches(expected::nextDirectory, page.directories())
                    || !matches(expected::nextFile, page.files())) {
                throw mismatch(file);
            }
            lastPageDigest = hash;
            ordinal++;
            return page;
        }

        long completedPages() { return ordinal; }
        String lastPageDigest() { return lastPageDigest; }

        private static <T> boolean matches(Next<T> expected, List<T> page) throws IOException {
            for (T row : page) if (!row.equals(expected.get())) return false;
            return true;
        }

        private static IOException mismatch(Path file) {
            return new PrimaryLobbyInstaller.IdentityException("Lobby copy inventory differs from sealed sources: " + file);
        }

        @Override public void close() throws IOException {
            closed = true;
            expected.close();
        }
    }

    static void requireMatches(Path path, LobbyCopyInventory expected, IoCancellation cancellation) throws IOException {
        try (var cursor = open(path, expected, cancellation)) {
            while (cursor.next() != null) {}
        }
    }

    static void copy(Path path, LobbyCopyInventory expected, Path target, java.util.function.Function<String, Path> source,
            IoCancellation cancellation, PrimaryLobbyInstaller.Checkpoint checkpoint) throws IOException {
        copy(path, expected, target, source, cancellation, checkpoint, null);
    }

    static void copyRetained(Path path, RetainedLobbyCopyInventory expected, Path target, java.util.function.Function<String, Path> source,
            IoCancellation cancellation, PrimaryLobbyInstaller.Checkpoint checkpoint) throws IOException {
        String rootDigest = LobbyCopyPlan.digest(path, cancellation);
        var saved = LobbyCopyProgress.load(path, expected, rootDigest);
        expected.requirePartial(target, source);
        copy(path, expected, target, source, cancellation, checkpoint, new Resume(rootDigest, saved));
    }

    private record Resume(String rootDigest, LobbyCopyProgress saved) {}

    private static void requireCopied(Page page, Path target) throws IOException {
        for (String name : page.directories()) {
            if (!Files.isDirectory(PackagePaths.resolve(target, name), LinkOption.NOFOLLOW_LINKS))
                throw new PrimaryLobbyInstaller.IdentityException("Missing checkpointed lobby copy directory: " + name);
        }
        for (var file : page.files()) {
            Path destination = PackagePaths.resolve(target, file.path());
            PrimaryLobbyFiles.checkFile(destination);
            if (Files.size(destination) != file.length())
                throw new PrimaryLobbyInstaller.IdentityException("Incomplete checkpointed lobby copy file: " + destination);
        }
    }

    private static void copy(Path path, LobbyCopyInventory expected, Path target, java.util.function.Function<String, Path> source,
            IoCancellation cancellation, PrimaryLobbyInstaller.Checkpoint checkpoint, Resume resume) throws IOException {
        try (var cursor = open(path, expected, cancellation)) {
            if (resume != null && resume.saved() != null) {
                var saved = resume.saved();
                while (cursor.completedPages() < saved.completedPages()) {
                    Page page = cursor.next();
                    if (page == null) throw new PrimaryLobbyInstaller.IdentityException("Lobby copy progress exceeds its inventory: " + path);
                    requireCopied(page, target);
                }
                if (!saved.lastPageDigest().equals(cursor.lastPageDigest()))
                    throw new PrimaryLobbyInstaller.IdentityException("Lobby copy progress differs from its inventory: " + path);
            }
            PrimaryLobbyFiles.mkdir(target);
            for (Page page; (page = cursor.next()) != null;) {
                for (String name : page.directories()) {
                    cancellation.check();
                    PrimaryLobbyFiles.mkdir(PackagePaths.resolve(target, name));
                }
                for (var file : page.files()) {
                    Path destination = PackagePaths.resolve(target, file.path());
                    Path origin = source.apply(file.path());
                    if (resume != null && PrimaryLobbyFiles.exists(destination)) {
                        if (Files.size(destination) == file.length()) {
                            DurableFiles.forceFile(destination);
                            DurableFiles.forceDirectory(destination.getParent());
                            continue;
                        }
                        Files.delete(destination);
                    }
                    LobbyCopyPlan.copyFile(origin, destination, cancellation);
                    if (resume != null) {
                        cancellation.check();
                        if (Files.size(destination) != file.length() || !file.sha256().equals(LobbyCopyPlan.digest(destination, cancellation))) {
                            Files.delete(destination);
                            DurableFiles.forceDirectory(destination.getParent());
                            throw new CandidateContentRejected(CandidateContentRejected.Reason.ARTIFACT_INVALID,
                                "Retained lobby copy source differs from its sealed inventory: " + origin, null);
                        }
                        DurableFiles.forceFile(destination);
                        DurableFiles.forceDirectory(destination.getParent());
                    }
                    checkpoint.reached("bundle-copy-file");
                }
                if (resume != null) {
                    LobbyCopyProgress.store(path, expected, resume.rootDigest(), cursor, cancellation);
                    checkpoint.reached("bundle-copy-page");
                }
            }
        }
    }

    static void reconcile(Path descriptor, boolean absentAllowed) throws IOException {
        if (MetadataWriteSlots.present(descriptor)) {
            if (!absentAllowed || PrimaryLobbyFiles.exists(descriptor)) {
                if ("primary-lobby-copy-root".equals(PrimaryLobbyJournalStore.storedDocumentType(descriptor))) {
                    PrimaryLobbyJournalStore.read(descriptor, Root.class);
                } else {
                    PrimaryLobbyJournalStore.read(descriptor, Descriptor.class);
                }
            }
            MetadataWriteSlots.reconcile(descriptor);
        }
        Path pages = pageDirectory(descriptor);
        PrimaryLobbyFiles.checkDirectories(pages);
        if (Files.notExists(pages, LinkOption.NOFOLLOW_LINKS)) return;

        boolean published = PrimaryLobbyFiles.exists(descriptor);
        try (var slots = Files.newDirectoryStream(pages)) {
            for (Path slot : slots) {
                String name = slot.getFileName().toString();
                if (!name.startsWith(".") || !name.endsWith(".next")) continue;
                String committed = name.substring(1, name.length() - ".next".length());
                var target = pages.resolve(committed);
                if (ordinal(committed, ".page.json") != null) {
                    PrimaryLobbyJournalStore.reconcileSlot(target, LinkedPage.class, !published);
                } else if (ordinal(committed, ".json") != null) {
                    PrimaryLobbyJournalStore.reconcileSlot(target, Page.class, !published);
                }
            }
        }
    }

    private static Long ordinal(String name, String suffix) {
        if (!name.endsWith(suffix)) return null;
        String digits = name.substring(0, name.length() - suffix.length());
        if (!digits.matches("0|[1-9][0-9]{0,18}")) return null;
        try {
            return Long.parseLong(digits);
        } catch (NumberFormatException overflow) {
            return null;
        }
    }

    static boolean isPageName(String name) {
        return ordinal(name, ".page.json") != null || ordinal(name, ".json") != null;
    }

    private static Path pageDirectory(Path plan) {
        return plan.resolveSibling(plan.getFileName().toString().replace(".json", "-pages"));
    }
}
