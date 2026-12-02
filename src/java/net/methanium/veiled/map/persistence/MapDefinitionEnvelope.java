package net.methanium.veiled.map.persistence;

import com.google.gson.JsonObject;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

final class MapDefinitionEnvelope {
    private static final int MAGIC = 0x564D4446;
    static final int FORMAT = 1;

    private record Root(byte[] bytes, JsonObject json, CartographyArchiveRef reference) {}

    record Opened(MapDefinition definition, CartographyArchive.Opened cartography) implements AutoCloseable {
        @Override public void close() { cartography.close(); }
    }

    private MapDefinitionEnvelope() {}

    static void write(Path file, MapDefinition definition) throws IOException {
        var archive = Files.createTempFile(file.getParent(), ".map-cartography-", ".tmp");
        try {
            CartographyArchive.write(archive, definition.cartography());
            var reference = MapCartographyFiles.inspect(archive);
            byte[] json = StrictJson.GSON.toJson(MapCartographyFiles.metadata(definition, reference)).getBytes(StandardCharsets.UTF_8);
            if (json.length > MapStore.MAX_DOCUMENT_BYTES) throw new IOException("Published map metadata exceeds its byte limit");
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
                output.writeInt(MAGIC);
                output.writeInt(FORMAT);
                output.writeInt(json.length);
                output.write(json);
                Files.copy(archive, output);
            }
        } finally {
            Files.deleteIfExists(archive);
        }
    }

    static Opened open(DataInputStream input, long length, String mapId) throws IOException {
        var root = root(input, length, MapStore.MAX_DOCUMENT_BYTES);
        var definition = MapStore.decodeMetadata(root.json(), mapId, true);
        var book = CartographyArchive.openVerified(input, root.reference());
        return new Opened(definition.withCartography(book.document()), book);
    }

    static void materialize(DataInputStream input, long length, Path metadata, PackageScratch scratch,
            IoCancellation cancellation, int maximumJsonBytes, long maximumArchiveBytes) throws IOException {
        var root = root(input, length, maximumJsonBytes);
        var reference = root.reference();
        if (reference.bytes() > maximumArchiveBytes) throw new IOException("Map cartography exceeds the materialization byte limit");
        var archive = reference.path(metadata.getParent());
        Files.createDirectories(archive.getParent());
        try (var output = scratch.open(archive, reference.bytes())) {
            FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
        }
        MapCartographyFiles.verify(reference, archive);
        scratch.write(metadata, root.bytes());
    }

    private static Root root(DataInputStream input, long length, int maximumJsonBytes) throws IOException {
        if (input.readInt() != MAGIC || input.readInt() != FORMAT) throw new IOException("Unsupported map definition envelope");
        int jsonLength = input.readInt();
        if (jsonLength <= 0 || jsonLength > maximumJsonBytes || jsonLength >= length - 3 * Integer.BYTES) {
            throw new IOException("Invalid map definition envelope metadata length");
        }
        byte[] jsonBytes = input.readNBytes(jsonLength);
        if (jsonBytes.length != jsonLength) throw new IOException("Incomplete map definition metadata");
        var json = StrictJson.parse(jsonBytes);
        var reference = MapCartographyFiles.reference(json);
        if (reference == null || reference.bytes() != length - 3 * Integer.BYTES - jsonLength) {
            throw new IOException("Incomplete map definition cartography reference");
        }
        return new Root(jsonBytes, json, reference);
    }
}
