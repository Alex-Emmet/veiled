package net.methanium.veiled.hosting.catalogue.archive;

import com.google.gson.JsonObject;
import java.io.DataInputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

public record CartographyArchiveRef(int format, long bytes, String sha256) {
    public static final int MAP_SCHEMA = 12;
    public static final int MAGIC = 0x56434150;
    public static final int LEGACY_FORMAT = 1;
    public static final int INDEXED_FORMAT = 2;
    public static final int SPARSE_FORMAT = 3;
    public static final int FORMAT = SPARSE_FORMAT;
    public static final String FIELD = "cartographyArchive";
    private static final String DIRECTORY = "cartography/";

    public CartographyArchiveRef {
        if (!supports(format) || bytes <= 0) throw new IllegalArgumentException("Invalid cartography archive format or length");
        PackagePaths.requireHash(sha256);
    }

    public static boolean supports(int format) {
        return format == LEGACY_FORMAT || format == INDEXED_FORMAT || format == SPARSE_FORMAT;
    }

    public static int encodedFormat(Path path) throws IOException {
        try (var input = new DataInputStream(Files.newInputStream(path))) {
            if (input.readInt() != MAGIC) throw new IOException("Invalid cartography archive signature");
            int version = input.readInt();
            if (!supports(version)) throw new IOException("Unsupported cartography archive format: " + version);
            return version;
        }
    }

    public void verifyFormat(Path path) throws IOException {
        if (encodedFormat(path) != format) throw new IOException("Cartography archive format differs from its reference");
    }

    public static CartographyArchiveRef read(JsonObject metadata) throws IOException {
        boolean archiveSchema = metadata.has("schemaVersion") && StrictJson.integer(metadata, "schemaVersion") == MAP_SCHEMA;
        if (archiveSchema != metadata.has(FIELD)) throw new IOException("Map schema requires a matching cartography archive reference");
        if (!archiveSchema) return null;
        if (!metadata.get(FIELD).isJsonObject() || metadata.has("cartography") && !metadata.get("cartography").isJsonNull()) {
            throw new IOException("Invalid map cartography archive metadata");
        }
        return StrictJson.decode(metadata.getAsJsonObject(FIELD), CartographyArchiveRef.class);
    }

    private String relativePath() {
        return DIRECTORY + sha256 + ".bin";
    }

    public Path path(Path mapDirectory) {
        return mapDirectory.resolve(relativePath());
    }

    public PackageFile packageFile(String definition) {
        return new PackageFile(directory(definition) + relativePath(), bytes, sha256);
    }

    static boolean archivePath(String path, String definition) {
        String prefix = directory(definition) + DIRECTORY;
        return path.startsWith(prefix) && path.substring(prefix.length()).matches("[a-f0-9]{64}\\.bin");
    }

    private static String directory(String definition) {
        return definition.substring(0, definition.lastIndexOf('/') + 1);
    }
}
