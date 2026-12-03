package net.methanium.veiled.infrastructure.world.template;

import com.google.gson.Gson;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.hosting.catalogue.archive.SortedPathInventory;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.security.DigestInputStream;
import java.security.DigestOutputStream;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Set;

final class StreamedTemplateInventory {
    private static final byte[] MAGIC = "VEILED_TEMPLATE_INVENTORY_1\n".getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_HEADER_BYTES = 4096;
    private static final int MAX_RECORD_BYTES = 512 + 1 + 19 + 1 + 64;
    private static final Gson JSON = new Gson();
    record Header(String templateId, long revision, String stemSourceId, long entryCount, String inventorySha256) {}

    private StreamedTemplateInventory() {}

    static boolean supports(Path root) throws IOException {
        try (var input = Files.newInputStream(root.resolve("manifest.json"), LinkOption.NOFOLLOW_LINKS)) {
            return Arrays.equals(MAGIC, input.readNBytes(MAGIC.length));
        }
    }

    static void write(Path root, String id, long revision, String stem, IoCancellation cancellation) throws IOException {
        Path body = Files.createTempFile("veiled-template-manifest-", ".inventory");
        try {
            long count = 0;
            var digest = PackageHashes.sha256Digest();
            try (var index = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check);
                    var names = enumerate(root, index, cancellation);
                    var output = new BufferedOutputStream(new DigestOutputStream(Files.newOutputStream(body), digest))) {
                for (String name; (name = names.next()) != null;) {
                    cancellation.check();
                    Path file = PackagePaths.resolve(root, name);
                    String record = name + "\t" + Files.size(file) + "\t" + TemplateManifest.digest(file, cancellation) + "\n";
                    output.write(record.getBytes(StandardCharsets.US_ASCII));
                    count = Math.incrementExact(count);
                }
            }
            var header = new Header(id, revision, stem, count, HexFormat.of().formatHex(digest.digest()));
            byte[] bytes = JSON.toJson(header).getBytes(StandardCharsets.US_ASCII);
            if (bytes.length > MAX_HEADER_BYTES) throw invalid("Oversized template inventory descriptor");
            try (var output = new BufferedOutputStream(Files.newOutputStream(root.resolve("manifest.json"), StandardOpenOption.CREATE_NEW));
                    var input = new CancellationInputStream(Files.newInputStream(body), cancellation::check)) {
                output.write(MAGIC);
                output.write(bytes);
                output.write('\n');
                input.transferTo(output);
            }
        } finally {
            Files.deleteIfExists(body);
        }
    }

    static String validate(Path root, String id, long revision, boolean hashes, IoCancellation cancellation) throws IOException {
        try (var file = Files.newInputStream(root.resolve("manifest.json"), LinkOption.NOFOLLOW_LINKS);
                var input = new BufferedInputStream(new CancellationInputStream(file, cancellation::check))) {
            if (!Arrays.equals(MAGIC, input.readNBytes(MAGIC.length))) throw invalid("Invalid template inventory magic");
            var header = header(input);
            if (!id.equals(header.templateId()) || revision != header.revision() || header.entryCount() < 1) {
                throw invalid("Template inventory identity mismatch");
            }
            TemplateManifest.requireStructure(root, header.stemSourceId());

            var digest = PackageHashes.sha256Digest();
            var records = new DigestInputStream(input, digest);
            try (var index = new SortedPathInventory(String.CASE_INSENSITIVE_ORDER, cancellation::check);
                    var names = enumerate(root, index, cancellation)) {
                long count = 0;
                for (String name; (name = names.next()) != null;) {
                    cancellation.check();
                    var record = line(records, MAX_RECORD_BYTES);
                    if (record == null || count >= header.entryCount()) throw invalid("Incomplete template inventory");
                    verifyRecord(root, name, record, hashes, cancellation);
                    count = Math.incrementExact(count);
                }
                if (count != header.entryCount() || records.read() != -1
                        || !HexFormat.of().formatHex(digest.digest()).equals(header.inventorySha256()))
                    throw invalid("Template inventory count or digest mismatch");
            }
            return header.inventorySha256();
        } catch (IllegalArgumentException | ArithmeticException malformed) {
            throw new TemplateManifest.InvalidManifest("Invalid streamed template inventory", malformed);
        }
    }

    private static SortedPathInventory.Cursor enumerate(Path root, SortedPathInventory index, IoCancellation cancellation)
            throws IOException {
        Path manifest = root.resolve("manifest.json");
        try {
            TemplateManifest.visitFiles(root, cancellation, path -> {
                if (path.equals(manifest)) return;
                String name = PackagePaths.relative(root, path);
                if (name.equalsIgnoreCase("manifest.json")) throw invalid("Conflicting template path " + name);
                index.add(name);
            });
            return index.finish();
        } catch (SortedPathInventory.DuplicatePath failure) {
            throw new TemplateManifest.InvalidManifest("Conflicting template path", failure);
        }
    }

    private static Header header(InputStream input) throws IOException {
        String line = line(input, MAX_HEADER_BYTES);
        if (line == null) throw invalid("Missing template inventory descriptor");
        com.google.gson.JsonObject json;
        try {
            json = StrictJson.parse(line.getBytes(StandardCharsets.US_ASCII));
            StrictJson.integer(json, "revision");
            StrictJson.integer(json, "entryCount");
        } catch (IOException | RuntimeException malformed) {
            throw new TemplateManifest.InvalidManifest("Invalid template inventory descriptor", malformed);
        }
        if (!json.keySet().equals(Set.of("templateId", "revision", "stemSourceId", "entryCount", "inventorySha256")))
            throw invalid("Invalid template inventory descriptor");
        var header = JSON.fromJson(json, Header.class);
        if (!JSON.toJsonTree(header).equals(json)) throw invalid("Noncanonical template inventory descriptor");
        PackagePaths.requireHash(header.inventorySha256());
        return header;
    }

    private static void verifyRecord(Path root, String name, String record, boolean hashes, IoCancellation cancellation) throws IOException {
        String[] fields = record.split("\t", -1);
        if (fields.length != 3 || !name.equals(fields[0]) || !fields[1].matches("0|[1-9][0-9]{0,18}"))
            throw invalid("Unexpected template inventory record for " + name);
        long length = Long.parseLong(fields[1]);
        String digest = PackagePaths.requireHash(fields[2]);
        Path path = PackagePaths.resolve(root, name);
        if (Files.size(path) != length || hashes && !digest.equals(TemplateManifest.digest(path, cancellation)))
            throw invalid("Template integrity check failed for " + name);
    }

    private static String line(InputStream input, int maximum) throws IOException {
        var line = new StringBuilder();
        for (int next; (next = input.read()) != -1;) {
            if (next == '\n') return line.toString();
            if (next > 127 || line.length() == maximum) throw invalid("Invalid or oversized template inventory record");
            line.append((char) next);
        }
        if (!line.isEmpty()) throw invalid("Truncated template inventory record");
        return null;
    }

    private static TemplateManifest.InvalidManifest invalid(String message) { return new TemplateManifest.InvalidManifest(message); }
}
