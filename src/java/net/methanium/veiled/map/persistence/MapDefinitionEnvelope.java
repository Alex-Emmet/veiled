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
import net.methanium.veiled.map.publication.PublishedOpticalEvidence;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

final class MapDefinitionEnvelope {
    private static final int MAGIC = 0x564D4446;
    static final int FORMAT = 1;
    static final int BOUND_FORMAT = 2;
    static final int OPTICAL_FORMAT = 3;
    private static final int MAX_BINDING_BYTES = 4096;

    record Attachments(int format, byte[] bindings, byte[] optical) {}

    private record Root(byte[] bytes, JsonObject json, CartographyArchiveRef reference, Attachments attachments) {}

    record Opened(MapDefinition definition, CartographyArchive.Opened cartography, Attachments attachments) implements AutoCloseable {
        @Override public void close() { if (cartography != null) cartography.close(); }
    }

    private MapDefinitionEnvelope() {}

    static void write(Path file, MapDefinition definition, Attachments attachments) throws IOException {
        var archive = definition.hasCartography()
            ? Files.createTempFile(file.getParent(), ".map-cartography-", ".tmp") : null;
        try {
            JsonObject metadata;
            if (archive != null) {
                CartographyArchive.write(archive, definition.cartography());
                metadata = MapCartographyFiles.metadata(definition, MapCartographyFiles.inspect(archive));
            } else {
                metadata = MapJson.create().toJsonTree(definition).getAsJsonObject();
            }
            byte[] json = StrictJson.GSON.toJson(metadata).getBytes(StandardCharsets.UTF_8);
            byte[] bindings = attachments.bindings();
            byte[] optical = attachments.optical();
            if (json.length > MapStore.MAX_DOCUMENT_BYTES) throw new IOException("Published map metadata exceeds its byte limit");
            if (bindings != null && bindings.length > MAX_BINDING_BYTES) throw new IOException("Publication product bindings exceed their byte limit");
            try (var output = new DataOutputStream(new BufferedOutputStream(Files.newOutputStream(file)))) {
                output.writeInt(MAGIC);
                output.writeInt(attachments.format());
                output.writeInt(json.length);
                output.write(json);
                if (attachments.format() >= BOUND_FORMAT) {
                    output.writeInt(bindings == null ? 0 : bindings.length);
                    if (bindings != null) output.write(bindings);
                }
                if (attachments.format() == OPTICAL_FORMAT) {
                    output.writeInt(optical == null ? 0 : optical.length);
                    if (optical != null) output.write(optical);
                }
                if (archive != null) Files.copy(archive, output);
            }
        } finally {
            if (archive != null) Files.deleteIfExists(archive);
        }
    }

    static Opened open(DataInputStream input, long length, String mapId) throws IOException {
        var root = root(input, length, MapStore.MAX_DOCUMENT_BYTES);
        var definition = MapStore.decodeMetadata(root.json(), mapId, true);
        if (root.reference() == null) return new Opened(definition, null, root.attachments());
        var book = CartographyArchive.openVerified(input, root.reference());
        return new Opened(definition.withCartography(book.document()), book, root.attachments());
    }

    static Opened readMetadata(DataInputStream input, long length, String mapId) throws IOException {
        var root = root(input, length, MapStore.MAX_DOCUMENT_BYTES);
        if (root.reference() != null
                && input.transferTo(java.io.OutputStream.nullOutputStream()) != root.reference().bytes()) {
            throw new IOException("Published map cartography length differs");
        }
        return new Opened(MapStore.decodeMetadata(root.json(), mapId, true), null, root.attachments());
    }

    static Attachments materialize(DataInputStream input, long length, Path metadata, PackageScratch scratch,
            IoCancellation cancellation, int maximumJsonBytes, long maximumArchiveBytes) throws IOException {
        var root = root(input, length, maximumJsonBytes);
        var reference = root.reference();
        if (reference != null) {
            if (reference.bytes() > maximumArchiveBytes) throw new IOException("Map cartography exceeds the materialization byte limit");
            var archive = reference.path(metadata.getParent());
            Files.createDirectories(archive.getParent());
            try (var output = scratch.open(archive, reference.bytes())) {
                FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
            }
            MapCartographyFiles.verify(reference, archive);
        }
        scratch.write(metadata, root.bytes());
        return root.attachments();
    }

    private static Root root(DataInputStream input, long length, int maximumJsonBytes) throws IOException {
        if (input.readInt() != MAGIC) throw new IOException("Unsupported map definition envelope");
        int format = input.readInt();
        if (format != FORMAT && format != BOUND_FORMAT && format != OPTICAL_FORMAT) {
            throw new IOException("Unsupported map definition envelope");
        }
        int jsonLength = input.readInt();
        if (jsonLength <= 0 || jsonLength > maximumJsonBytes || jsonLength >= length - 3 * Integer.BYTES) {
            throw new IOException("Invalid map definition envelope metadata length");
        }
        byte[] jsonBytes = input.readNBytes(jsonLength);
        if (jsonBytes.length != jsonLength) throw new IOException("Incomplete map definition metadata");
        var json = StrictJson.parse(jsonBytes);
        var reference = MapCartographyFiles.reference(json);
        long remaining = length - 3 * Integer.BYTES - jsonLength;
        byte[] bindings = null;
        if (format >= BOUND_FORMAT) {
            int bindingLength = input.readInt();
            int minimum = format == BOUND_FORMAT ? Integer.BYTES : 0;
            if (bindingLength < minimum || bindingLength > MAX_BINDING_BYTES || bindingLength > remaining - Integer.BYTES) {
                throw new IOException("Invalid publication product binding length");
            }
            if (bindingLength != 0) {
                bindings = input.readNBytes(bindingLength);
                if (bindings.length != bindingLength) throw new IOException("Incomplete publication product bindings");
            }
            remaining -= Integer.BYTES + (long) bindingLength;
        }
        byte[] optical = null;
        if (format == OPTICAL_FORMAT) {
            int opticalLength = input.readInt();
            if (opticalLength < 0 || opticalLength > PublishedOpticalEvidence.MAX_BYTES || opticalLength > remaining - Integer.BYTES) {
                throw new IOException("Invalid publication optical evidence length");
            }
            if (opticalLength != 0) {
                optical = input.readNBytes(opticalLength);
                if (optical.length != opticalLength) throw new IOException("Incomplete publication optical evidence");
            }
            remaining -= Integer.BYTES + (long) opticalLength;
        }
        if (reference == null ? format == FORMAT || remaining != 0 : reference.bytes() != remaining) {
            throw new IOException("Incomplete map definition cartography reference");
        }
        if (reference == null && input.read() != -1) throw new IOException("Trailing map definition data");
        return new Root(jsonBytes, json, reference, new Attachments(format, bindings, optical));
    }
}
