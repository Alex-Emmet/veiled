package net.methanium.veiled.server.lobby.inventory;

import java.io.IOException;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.server.lobby.LobbyRelease;

public sealed interface LobbyArtifactInventory {
    record Inline(List<LobbyRelease.Artifact> rows) implements LobbyArtifactInventory {
        public Inline {
            if (rows.isEmpty() || rows.size() > 131_072) throw new IllegalArgumentException("Invalid historical lobby inventory");
            rows = List.copyOf(rows);
        }
    }

    record Paged(int format, String locator, String rootSha256, String contentSha256, long entries,
            long totalBytes, boolean pinnedNavigation, LobbyRelease.Artifact cartography) implements LobbyArtifactInventory {
        public Paged {
            PackagePaths.requireCanonical(locator);
            PackagePaths.requireHash(rootSha256);
            PackagePaths.requireHash(contentSha256);
            if (format != 1 || entries <= 0 || totalBytes < 0
                    || !locator.equals("inventory/" + rootSha256 + "/root.json"))
                throw new IllegalArgumentException("Invalid paged lobby inventory reference");
        }
    }

    interface Cursor extends AutoCloseable {
        LobbyRelease.Artifact next() throws IOException;
        @Override void close() throws IOException;
    }
}
