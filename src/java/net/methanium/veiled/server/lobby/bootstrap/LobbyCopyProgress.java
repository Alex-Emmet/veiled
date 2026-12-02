package net.methanium.veiled.server.lobby.bootstrap;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

record LobbyCopyProgress(UUID owner, UUID operation, LobbyReleaseIdentity identity, String rootDigest,
        long completedPages, String lastPageDigest) {
    static final String FILE = "copy-progress.json";

    LobbyCopyProgress {
        if (owner == null || operation == null || identity == null || completedPages <= 0)
            throw new IllegalArgumentException("Invalid lobby copy progress");
        PackagePaths.requireHash(rootDigest);
        PackagePaths.requireHash(lastPageDigest);
    }

    static Path path(Path plan) {
        return plan.resolveSibling(FILE);
    }

    static LobbyCopyProgress load(Path plan, LobbyCopyInventory expected, String rootDigest) throws IOException {
        Path progress = path(plan);
        PrimaryLobbyJournalStore.reconcileSlot(progress, LobbyCopyProgress.class, true);
        if (Files.notExists(progress, LinkOption.NOFOLLOW_LINKS)) return null;

        var saved = PrimaryLobbyJournalStore.read(progress, LobbyCopyProgress.class);
        if (!saved.owner().equals(expected.saveOwnerId()) || !saved.operation().equals(expected.operationId())
                || !saved.identity().equals(expected.identity()) || !saved.rootDigest().equals(rootDigest)) {
            throw new PrimaryLobbyInstaller.IdentityException("Foreign lobby copy progress: " + progress);
        }
        return saved;
    }

    static void store(Path plan, LobbyCopyInventory expected, String rootDigest, LobbyCopyPlanStore.Cursor cursor,
            IoCancellation cancellation) throws IOException {
        cancellation.check();
        var progress = new LobbyCopyProgress(expected.saveOwnerId(), expected.operationId(), expected.identity(),
            rootDigest, cursor.completedPages(), cursor.lastPageDigest());
        PrimaryLobbyJournalStore.write(path(plan), LobbyCopyProgress.class, progress);
    }
}
