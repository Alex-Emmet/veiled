package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.packageio.PathSourcePackage;
import net.methanium.veiled.map.packageio.PathSourcePackage.Manifest;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public final class PathSourcePackageTool {
    private PathSourcePackageTool() {}

    public static void main(String[] args) throws IOException, SQLException {
        Object result = args.length == 3 && args[0].equals("migrate-schema")
            ? SourceSchemaMigration.activate(Path.of(args[1]), UUID.fromString(args[2]))
            : run(args, new IoCancellation());
        System.out.println(StrictJson.GSON.toJson(result));
    }

    static Manifest run(String[] args, IoCancellation cancellation) throws IOException, SQLException {
        if (args.length == 3 && args[0].equals("import")) {
            return PathSourcePackageImport.stage(Path.of(args[1]), Path.of(args[2]), cancellation);
        }
        if (args.length != 5 || !args[0].equals("export")) {
            throw new IllegalArgumentException("Usage: sourcePackage export <database-directory> <source-map-uuid> "
                + "<revision-ordinal|published> <output-file> | sourcePackage import <package-file> <new-generation-directory>"
                + " | sourcePackage migrate-schema <storage-directory> <operation-uuid>");
        }
        try (var database = H2SourceDatabase.open(Path.of(args[1]), 1)) {
            var map = UUID.fromString(args[2]);
            Revision revision;
            UUID operation = null;
            if (args[3].equals("published")) {
                var head = database.publications().head(map).orElseThrow(() -> new IOException("Source map has no published head"));
                var intent = head.manifest().intent();
                revision = intent.source();
                operation = intent.id();
            } else {
                revision = new Revision(map, Long.parseLong(args[3]));
            }
            try (var source = database.repository().pin(revision)) {
                return PathSourcePackage.export(Path.of(args[4]), database.repository(),
                    PathSourcePackage.origin(source, operation), cancellation);
            }
        }
    }
}
