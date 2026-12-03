package net.methanium.veiled.map.packageio;

import static net.methanium.veiled.map.persistence.PathSourceRepository.*;

import com.google.gson.Gson;
import com.google.gson.JsonObject;
import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CancellationException;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.AuthoredNavigation;
import net.methanium.veiled.map.persistence.AuthoredNavigation.*;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.persistence.PathSourceScan;

public final class PathSourcePackage {
    public static final String FORMAT = "veiled-path-source-v1";
    public static final String AUTHORED_FORMAT = "veiled-path-source-v2";
    public static final Allowance PAGE = new Allowance(128, 128 * 1_024, 256);
    private static final int MAX_RECORD_BYTES = 4_096;
    private static final Gson JSON = MapJson.geometryV1().disableHtmlEscaping().create();

    public record Origin(String format, Revision revision, UUID publicationOperation) {
        public Origin {
            if (!FORMAT.equals(format) && !AUTHORED_FORMAT.equals(format)) throw new IllegalArgumentException("Unsupported path source package format: " + format);
            Objects.requireNonNull(revision);
        }
    }

    public record Manifest(Origin origin, long rows, String sha256) {}
    private record Seal(long rows, String sha256) {}
    private record DestinationRow(UUID id, DestinationKind destinationKind, PositionRegion target,
            LocationPresentation presentation) {}

    private enum Section {
        TOMBSTONE(Tombstone.class), POINT(Point.class), LINK(Link.class), DESTINATION(DestinationRow.class),
        POLICY(Policy.class), APPROACH(Approach.class),
        ROUTING(RoutingSettings.class), CORRIDOR(Corridor.class), CONTROL(Control.class), GATE(Gate.class),
        ENTRY_REGION(EntryRegion.class), ENTRY_BINDING(EntryBinding.class), ORIGIN_DOMAIN(OriginDomain.class),
        ORIGIN_MEMBER(OriginMember.class), REQUIRED_ROUTE(RequiredRoute.class);

        private final Class<?> payload;

        Section(Class<?> payload) { this.payload = payload; }
    }

    public interface Visitor {
        void begin(Origin origin) throws IOException;
        void tombstone(Tombstone tombstone) throws IOException;
        void value(Value value) throws IOException;
    }

    private PathSourcePackage() {}

    public static Origin origin(View source, UUID publicationOperation) {
        return new Origin(source.routingSettings().isPresent() ? AUTHORED_FORMAT : FORMAT, source.revision(), publicationOperation);
    }

    public static byte[] authoredRow(AuthoredNavigation.Row value) throws IOException {
        return bytes(row(Section.valueOf(value.kind().name()), value));
    }

    public static Manifest export(Path output, PathSourceRepository repository, Origin origin, IoCancellation cancellation)
            throws IOException {
        Path parent = output.toAbsolutePath().getParent();
        long limit = PackageLimits.deployment().maximumFileBytes();
        Path staging = Files.createTempFile(parent, ".path-source-", ".tmp");
        try (var source = repository.pin(origin.revision()); var scratch = PackageScratch.track(parent)) {
            Manifest manifest;
            try (var stream = new BufferedOutputStream(scratch.open(staging, limit, StandardOpenOption.WRITE, LinkOption.NOFOLLOW_LINKS))) {
                manifest = encode(stream, source, origin, cancellation);
            }
            var verified = read(staging, cancellation, new Visitor() {
                @Override public void begin(Origin origin) {}
                @Override public void tombstone(Tombstone tombstone) {}
                @Override public void value(Value value) {}
            });
            if (!manifest.equals(verified)) throw new IOException("Path source package changed during export");
            cancellation.check();
            DurableFiles.forceFile(staging);
            Files.createLink(output, staging);
            DurableFiles.forceDirectory(parent);
            return verified;
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    public static void reconcile(View source, Manifest expected, IoCancellation cancellation) throws IOException {
        if (!encode(OutputStream.nullOutputStream(), source, expected.origin(), cancellation).equals(expected)) {
            throw new IOException("Imported source differs from its package manifest");
        }
    }

    static Manifest encode(OutputStream output, View source, Origin origin, IoCancellation cancellation)
            throws IOException {
        if (!source.revision().equals(origin.revision())) throw new IOException("Path source revision differs from manifest");
        boolean authored = AUTHORED_FORMAT.equals(origin.format());
        if (authored != source.routingSettings().isPresent()) throw new IOException("Package format differs from source semantics");
        var writer = new Writer(output);
        writer.append(JSON.toJsonTree(origin).getAsJsonObject());
        scan(source, source::tombstones, cancellation, deleted -> writer.append(row(Section.TOMBSTONE, deleted)));
        scan(source, source::points, cancellation, point -> writer.append(row(Section.POINT, new Point(point))));
        scan(source, source::links, cancellation, link -> writer.append(row(Section.LINK, new Link(link))));
        scan(source, source::destinations, cancellation, destination -> writer.append(row(Section.DESTINATION,
            new DestinationRow(destination.id(), destination.destinationKind(), destination.target(), destination.presentation().orElse(null)))));
        scan(source, source::tombstones, cancellation, deleted -> {
            if (deleted.kind() == Kind.DESTINATION) writer.policy(source.policy(deleted.id()));
        });
        scan(source, source::destinations, cancellation, destination -> writer.policy(source.policy(destination.id())));
        scan(source, source::approaches, cancellation, approach -> writer.append(row(Section.APPROACH, approach)));

        if (authored) {
            for (Kind kind : Kind.values()) {
                if (!kind.authoredNavigation()) continue;
                var type = Section.valueOf(kind.name());
                scan(source, (after, allowance) -> source.authored(kind, after, allowance), cancellation,
                    value -> writer.append(row(type, value)));
            }
        }

        var seal = new Seal(writer.lines - 1, hex(writer.digest));
        output.write(bytes(JSON.toJsonTree(seal).getAsJsonObject()));
        return new Manifest(origin, seal.rows(), seal.sha256());
    }

    public static Manifest read(Path packageFile, IoCancellation cancellation, Visitor visitor) throws IOException {
        cancellation.check();
        long limit = PackageLimits.deployment().maximumFileBytes();
        if (!Files.isRegularFile(packageFile, LinkOption.NOFOLLOW_LINKS) || Files.size(packageFile) > limit) {
            throw new IOException("Path source package is not a regular file within the package byte limit");
        }
        try (var stream = new BufferedInputStream(Files.newInputStream(packageFile, LinkOption.NOFOLLOW_LINKS))) {
            var digest = PackageHashes.sha256Digest();
            byte[] header = line(stream, limit);
            var document = StrictJson.parse(header);
            var format = document.get("format");
            if (format == null || !format.isJsonPrimitive()
                    || (!FORMAT.equals(format.getAsString()) && !AUTHORED_FORMAT.equals(format.getAsString()))) {
                throw new IOException("Unsupported path source package format");
            }
            var origin = decode(header, document, Origin.class);
            digest.update(header);
            visitor.begin(origin);
            long remaining = limit - header.length;
            long rows = 0;
            var section = Section.TOMBSTONE;
            boolean authored = AUTHORED_FORMAT.equals(origin.format());
            boolean settings = false;
            while (true) {
                cancellation.check();
                byte[] bytes = line(stream, remaining);
                remaining -= bytes.length;
                var record = StrictJson.parse(bytes);
                if (!record.has("type")) {
                    var seal = decode(bytes, record, Seal.class);
                    if (authored != settings || seal.rows() != rows || !hex(digest).equals(seal.sha256()) || stream.read() != -1) {
                        throw new IOException("Path source package manifest does not match its rows");
                    }
                    return new Manifest(origin, rows, seal.sha256());
                }
                var next = readRow(bytes, record, visitor, section, authored, origin.revision().mapId());
                if (next == Section.ROUTING && settings) throw new IOException("Duplicate routing settings");
                settings |= next == Section.ROUTING;
                section = next;
                digest.update(bytes);
                rows++;
            }
        } catch (CancellationException cancelled) {
            throw cancelled;
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid path source package", invalid);
        }
    }

    private static Section readRow(byte[] bytes, JsonObject document, Visitor visitor, Section section, boolean authored,
            UUID map) throws IOException {
        var next = Section.valueOf(document.get("type").getAsString());
        var value = JSON.fromJson(document.get("value"), next.payload);
        if (value == null || next.compareTo(section) < 0 || !Arrays.equals(bytes, bytes(row(next, value)))) {
            throw new IOException("Path source package row is out of order or noncanonical");
        }
        switch (value) {
            case Tombstone deleted -> {
                if (deleted.kind().authoredNavigation() && !authored) throw new IOException("Authored tombstone in legacy source");
                visitor.tombstone(deleted);
            }
            case RoutingSettings settings -> {
                if (!authored || !map.equals(settings.id())) throw new IOException("Invalid package routing settings");
                visitor.value(settings);
            }
            case AuthoredNavigation.Row row -> {
                if (!authored) throw new IOException("Authored row in legacy source");
                visitor.value(row);
            }
            case DestinationRow destination -> visitor.value(new Destination(destination.id(), destination.destinationKind(),
                destination.target(), Optional.ofNullable(destination.presentation())));
            case Value live -> visitor.value(live);
            default -> throw new AssertionError(value);
        }
        return next;
    }

    private static <T> void scan(View source, PathSourceScan.Read<T> read, IoCancellation cancellation,
            PathSourceScan.Row<T> row) throws IOException {
        new PathSourceScan<>(source.revision(), read, PAGE).visitRows(cancellation::check, row);
    }

    private static final class Writer {
        private final OutputStream output;
        private final MessageDigest digest = PackageHashes.sha256Digest();
        private long lines;

        private Writer(OutputStream output) { this.output = output; }

        private void append(JsonObject document) throws IOException {
            byte[] bytes = bytes(document);
            digest.update(bytes);
            output.write(bytes);
            lines++;
        }

        private void policy(Optional<Policy> policy) throws IOException {
            if (policy.isPresent()) append(row(Section.POLICY, policy.orElseThrow()));
        }
    }

    private static String hex(MessageDigest digest) { return HexFormat.of().formatHex(digest.digest()); }

    private static JsonObject row(Section type, Object value) {
        var json = new JsonObject();
        json.addProperty("type", type.name());
        json.add("value", JSON.toJsonTree(value));
        return json;
    }

    private static byte[] bytes(JsonObject value) throws IOException {
        byte[] bytes = (JSON.toJson(value) + "\n").getBytes(StandardCharsets.UTF_8);
        if (bytes.length > MAX_RECORD_BYTES) throw new IOException("Path source package record exceeds its byte limit");
        return bytes;
    }

    private static byte[] line(InputStream stream, long remaining) throws IOException {
        var line = new ByteArrayOutputStream(256);
        long limit = Math.min(MAX_RECORD_BYTES, remaining);
        while (line.size() < limit) {
            int value = stream.read();
            if (value == -1) throw new IOException("Truncated path source package");
            line.write(value);
            if (value == '\n') return line.toByteArray();
        }
        throw new IOException("Path source package record or file exceeds its byte limit");
    }

    private static <T> T decode(byte[] bytes, JsonObject document, Class<T> type) throws IOException {
        var decoded = JSON.fromJson(document, type);
        if (!Arrays.equals(bytes, bytes(JSON.toJsonTree(decoded).getAsJsonObject()))) {
            throw new IOException("Noncanonical path source package " + type.getSimpleName());
        }
        return decoded;
    }
}
