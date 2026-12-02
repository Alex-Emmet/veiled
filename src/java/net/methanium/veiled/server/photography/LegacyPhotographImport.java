package net.methanium.veiled.server.photography;

import java.nio.file.Path;
import java.util.UUID;
import net.methanium.veiled.infrastructure.persistence.h2.H2SourceDatabase;

public final class LegacyPhotographImport {
    public static void main(String[] args) throws Exception {
        if (args.length != 3) {
            throw new IllegalArgumentException("Usage: importLegacyPhotographs <database-directory> <match-id> <legacy-directory>");
        }
        try (var owner = H2SourceDatabase.open(Path.of(args[0]), 1)) {
            var store = new PhotographStore(owner.publications().photographs(), UUID.fromString(args[1]));
            store.importLegacy(Path.of(args[2]));
        }
    }

    private LegacyPhotographImport() {}
}
