package net.methanium.veiled.infrastructure.world.template;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

public record TemplateManifest(String templateId, long revision, String stemSourceId, Map<String, FileDigest> files) {
    private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
    private static final String DOCUMENT_TYPE = "veiled-template-manifest";
    private static final Set<String> FIELDS = Set.of("templateId", "revision", "stemSourceId", "files");
    private static final int MAX_BYTES = 32 * 1024 * 1024;

    public static final class InvalidManifest extends IOException {
        InvalidManifest(String message) { super(message); }
        InvalidManifest(String message, Throwable cause) { super(message, cause); }
    }

    public record FileDigest(long size, String sha256) {}

    public static void write(Path root, String id, long revision, String stem) throws IOException {
        Map<String, FileDigest> files = new TreeMap<>();
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                if (path.equals(root.resolve("manifest.json"))) continue;
                if (Files.isSymbolicLink(path)) throw new IOException("Symlink in template");
                files.put(net.methanium.veiled.hosting.catalogue.archive.PackagePaths.relative(root, path), new FileDigest(Files.size(path), digest(path, new IoCancellation())));
            }
        }
        Files.writeString(root.resolve("manifest.json"), encode(new TemplateManifest(id, revision, stem, files)));
    }

    /** Publisher staging only. Preserve the committed hashes while converting legacy separators. */
    public static void makePortable(Path root, String id, long revision) throws IOException {
        TemplateManifest old = read(root);
        if (old == null || !id.equals(old.templateId()) || revision != old.revision() || old.files() == null) {
            throw new IOException("Invalid committed template manifest");
        }
        Map<String, FileDigest> portable = new TreeMap<>();
        for (var entry : old.files().entrySet()) {
            String name = entry.getKey().replace('\\', '/');
            if (name.equals("manifest.json")) continue;
            try { net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireCanonical(name); }
            catch (IllegalArgumentException invalid) { throw new IOException("Invalid legacy manifest path", invalid); }
            if (portable.putIfAbsent(name, entry.getValue()) != null) throw new IOException("Conflicting legacy manifest paths");
        }
        Files.writeString(root.resolve("manifest.json"), encode(new TemplateManifest(id, revision, old.stemSourceId(), portable)));
        validate(root, id, revision, true);
    }

    public static void validate(Path root, String id, long revision, boolean hashes) throws IOException {
        validate(root, id, revision, hashes, new IoCancellation());
    }

    public static void validate(Path root, String id, long revision, boolean hashes, IoCancellation cancellation) throws IOException {
        cancellation.check();
        TemplateManifest manifest = read(root);
        cancellation.check();
        if (manifest == null || !id.equals(manifest.templateId()) || revision != manifest.revision()
                || manifest.stemSourceId() == null || !manifest.stemSourceId().matches("[a-z0-9_.-]+:[a-z0-9/._-]+")
                || !regularFile(root.resolve("stem"))
                || !manifest.stemSourceId().equals(Files.readString(root.resolve("stem")).trim())
                || manifest.files() == null || !manifest.files().containsKey("stem")
                || !Files.readAttributes(root.resolve("dimension/region"), BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isDirectory()) {
            throw new InvalidManifest("Invalid template manifest: " + root);
        }
        var expected = new java.util.HashSet<>(manifest.files().keySet());
        var portableNames = new java.util.HashSet<String>();
        for (String name : expected) {
            cancellation.check();
            try { net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireCanonical(name); }
            catch (IllegalArgumentException invalid) { throw new InvalidManifest("Invalid manifest path", invalid); }
            if (!portableNames.add(name.toLowerCase(java.util.Locale.ROOT)) || name.equals("manifest.json")) {
                throw new InvalidManifest("Conflicting manifest path");
            }
        }
        expected.add("manifest.json");
        try (var paths = Files.walk(root)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                Path path = entries.next();
                var attributes = Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (attributes.isDirectory()) continue;

                if (!attributes.isRegularFile() || !expected.remove(net.methanium.veiled.hosting.catalogue.archive.PackagePaths.relative(root, path))) {
                    throw new InvalidManifest("Undeclared or unsafe template file: " + path);
                }
            }
        } catch (UncheckedIOException failure) {
            throw failure.getCause();
        }
        if (!expected.isEmpty()) throw new InvalidManifest("Missing template files: " + expected);
        for (var entry : manifest.files().entrySet()) {
            cancellation.check();
            Path path = net.methanium.veiled.hosting.catalogue.archive.PackagePaths.resolve(root, entry.getKey());
            FileDigest file = entry.getValue();
            if (file == null || file.size() < 0
                    || file.sha256() == null || !file.sha256().matches("[a-f0-9]{64}")
                    || !regularFile(path) || Files.size(path) != file.size()
                    || hashes && !digest(path, cancellation).equals(file.sha256())) {
                throw new InvalidManifest("Template integrity check failed: " + path);
            }
        }
    }

    private static boolean regularFile(Path path) throws IOException {
        return Files.readAttributes(path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS).isRegularFile();
    }

    private static String encode(TemplateManifest manifest) {
        return GSON.toJson(VersionedJsonEnvelope.wrap(DOCUMENT_TYPE, GSON.toJsonTree(manifest).getAsJsonObject()));
    }

    private static TemplateManifest read(Path root) throws IOException {
        Path manifest = root.resolve("manifest.json");
        byte[] bytes;
        try (var input = Files.newInputStream(manifest, LinkOption.NOFOLLOW_LINKS)) {
            bytes = input.readNBytes(MAX_BYTES + 1);
        }
        if (bytes.length > MAX_BYTES) throw new InvalidManifest("Template manifest exceeds its size limit: " + manifest);

        try {
            var json = VersionedJsonEnvelope.unwrapOrLegacy(StrictJson.parse(bytes), DOCUMENT_TYPE, FIELDS);
            StrictJson.integer(json, "revision");
            var files = json.get("files");
            if (!files.isJsonObject()) throw new IOException("Invalid manifest inventory");
            for (var entry : files.getAsJsonObject().entrySet()) {
                if (!entry.getValue().isJsonObject()) throw new IOException("Invalid manifest digest");
                var digest = entry.getValue().getAsJsonObject();
                if (!digest.keySet().equals(Set.of("size", "sha256"))) throw new IOException("Invalid manifest digest fields");
                StrictJson.integer(digest, "size");
            }
            var decoded = GSON.fromJson(json, TemplateManifest.class);
            if (!GSON.toJsonTree(decoded).equals(json)) throw new IOException("Noncanonical template manifest");
            return decoded;
        } catch (IOException | RuntimeException invalid) {
            throw new InvalidManifest("Invalid template manifest: " + manifest, invalid);
        }
    }

    private static String digest(Path path, IoCancellation cancellation) throws IOException {
        cancellation.check();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) {
                    cancellation.check();
                    digest.update(buffer, 0, read);
                }
            }
            cancellation.check();
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
