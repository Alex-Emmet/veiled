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
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

final class LobbyCopyPlanStore {
    private static final int ENTRIES_PER_PAGE = 512;
    private static final int MAX_PAGES = 4_096;

    record Page(List<String> directories, List<LobbyCopyPlan.File> files) {
        Page {
            directories = List.copyOf(directories);
            files = List.copyOf(files);
            if (directories.size() + files.size() > ENTRIES_PER_PAGE || directories.isEmpty() == files.isEmpty()) {
                throw new IllegalArgumentException("Invalid lobby copy inventory page");
            }
        }
    }

    record Descriptor(UUID owner, UUID operation, LobbyReleaseIdentity identity, List<String> pageDigests) {
        Descriptor {
            Objects.requireNonNull(owner);
            Objects.requireNonNull(operation);
            Objects.requireNonNull(identity);
            pageDigests = List.copyOf(pageDigests);
            if (pageDigests.isEmpty() || pageDigests.size() > MAX_PAGES) {
                throw new IllegalArgumentException("Invalid lobby copy inventory page count");
            }
            pageDigests.forEach(PackagePaths::requireHash);
        }
    }

    private LobbyCopyPlanStore() {}

    static void write(Path path, LobbyCopyPlan plan, IoCancellation cancellation) throws IOException {
        Path pages = pageDirectory(path);
        if (pageCount(plan.directories().size()) + pageCount(plan.files().size()) > MAX_PAGES) {
            throw new IOException("Lobby copy inventory exceeds its page limit");
        }
        if (!Files.notExists(path, LinkOption.NOFOLLOW_LINKS) || !Files.notExists(pages, LinkOption.NOFOLLOW_LINKS)) {
            throw new PrimaryLobbyInstaller.IdentityException("Lobby copy inventory already exists: " + path);
        }
        PrimaryLobbyFiles.mkdir(pages);
        var digests = new ArrayList<String>();
        for (int from = 0; from < plan.directories().size(); from += ENTRIES_PER_PAGE) {
            int to = Math.min(from + ENTRIES_PER_PAGE, plan.directories().size());
            appendPage(pages, digests, new Page(plan.directories().subList(from, to), List.of()), cancellation);
        }
        for (int from = 0; from < plan.files().size(); from += ENTRIES_PER_PAGE) {
            int to = Math.min(from + ENTRIES_PER_PAGE, plan.files().size());
            appendPage(pages, digests, new Page(List.of(), plan.files().subList(from, to)), cancellation);
        }
        var descriptor = new Descriptor(plan.saveOwnerId(), plan.operationId(), plan.identity(), digests);
        PrimaryLobbyJournalStore.write(path, Descriptor.class, descriptor);
    }

    static LobbyCopyPlan read(Path path, IoCancellation cancellation) throws IOException {
        var descriptor = PrimaryLobbyJournalStore.read(path, Descriptor.class);
        Path pages = pageDirectory(path);
        PrimaryLobbyFiles.checkDirectories(pages);
        var directories = new ArrayList<String>();
        var files = new ArrayList<LobbyCopyPlan.File>();
        for (int i = 0; i < descriptor.pageDigests().size(); i++) {
            cancellation.check();
            Path file = pages.resolve(i + ".json");
            var page = PrimaryLobbyJournalStore.read(file, Page.class);
            if (!descriptor.pageDigests().get(i).equals(LobbyCopyPlan.digest(file, cancellation))) {
                throw new PrimaryLobbyInstaller.IdentityException("Lobby copy inventory page differs from its descriptor: " + file);
            }
            directories.addAll(page.directories());
            files.addAll(page.files());
        }
        try (var entries = Files.list(pages)) {
            if (entries.limit(descriptor.pageDigests().size() + 1L).count() != descriptor.pageDigests().size()) {
                throw new PrimaryLobbyInstaller.IdentityException("Unexpected lobby copy inventory pages: " + pages);
            }
        }
        return new LobbyCopyPlan(descriptor.owner(), descriptor.operation(), descriptor.identity(), directories, files);
    }

    static void reconcilePageSlots(Path descriptor) throws IOException {
        Path pages = pageDirectory(descriptor);
        PrimaryLobbyFiles.checkDirectories(pages);
        if (Files.notExists(pages, LinkOption.NOFOLLOW_LINKS)) return;

        boolean published = PrimaryLobbyFiles.exists(descriptor);
        try (var files = Files.list(pages)) {
            for (var slot : files.toList()) {
                String name = slot.getFileName().toString();
                if (name.matches("\\.[0-9]{1,4}\\.json\\.next")) {
                    var target = slot.resolveSibling(name.substring(1, name.length() - ".next".length()));
                    PrimaryLobbyJournalStore.reconcileSlot(target, Page.class, !published);
                }
            }
        }
    }

    private static void appendPage(Path pages, List<String> digests, Page page, IoCancellation cancellation) throws IOException {
        cancellation.check();
        Path path = pages.resolve(digests.size() + ".json");
        PrimaryLobbyJournalStore.write(path, Page.class, page);
        digests.add(LobbyCopyPlan.digest(path, cancellation));
    }

    private static int pageCount(int entries) {
        return Math.ceilDiv(entries, ENTRIES_PER_PAGE);
    }

    private static Path pageDirectory(Path plan) {
        return plan.resolveSibling(plan.getFileName().toString().replace(".json", "-pages"));
    }
}
