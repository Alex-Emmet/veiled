package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.nio.file.Path;
import java.sql.SQLException;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.packageio.PathSourcePackage;
import net.methanium.veiled.map.packageio.PathSourcePackage.Manifest;
import net.methanium.veiled.map.packageio.PathSourcePackage.Origin;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;

public final class PathSourcePackageTool {
    private PathSourcePackageTool() {}

    public static void main(String[] args) throws IOException, SQLException {
        System.out.println(StrictJson.GSON.toJson(run(args, new IoCancellation())));
    }

    static Manifest run(String[] args, IoCancellation cancellation) throws IOException, SQLException {
        if (args.length == 3 && args[0].equals("import")) {
            return PathSourcePackageImport.stage(Path.of(args[1]), Path.of(args[2]), cancellation);
        }
        if (args.length != 5 || !args[0].equals("export")) {
            throw new IllegalArgumentException("Usage: sourcePackage export <database-directory> <source-map-uuid> "
                + "<revision-ordinal|published> <output-file> | sourcePackage import <package-file> <new-generation-directory>");
        }
        try (var database = H2SourceDatabase.open(Path.of(args[1]), 1)) {
            var map = UUID.fromString(args[2]);
            Origin origin;
            if (args[3].equals("published")) {
                var head = database.publications().head(map).orElseThrow(() -> new IOException("Source map has no published head"));
                var intent = head.manifest().intent();
                origin = new Origin(PathSourcePackage.FORMAT, intent.source(), intent.id());
            } else {
                origin = new Origin(PathSourcePackage.FORMAT, new Revision(map, Long.parseLong(args[3])), null);
            }
            return PathSourcePackage.export(Path.of(args[4]), database.repository(), origin, cancellation);
        }
    }
}
