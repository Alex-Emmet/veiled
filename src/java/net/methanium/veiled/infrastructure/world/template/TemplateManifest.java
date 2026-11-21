package net.methanium.veiled.infrastructure.world.template;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;

public record TemplateManifest(String templateId, long revision, String stemSourceId, Map<String, FileDigest> files) {
    private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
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
        Files.writeString(root.resolve("manifest.json"), GSON.toJson(new TemplateManifest(id, revision, stem, files)));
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
        Files.writeString(root.resolve("manifest.json"), GSON.toJson(new TemplateManifest(id, revision, old.stemSourceId(), portable)));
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
                || !manifest.stemSourceId().equals(Files.readString(root.resolve("stem")).trim())
                || manifest.files() == null || !manifest.files().containsKey("stem")
                || !Files.isDirectory(root.resolve("dimension/region"))) {
            throw new IOException("Invalid template manifest: " + root);
        }
        var expected = new java.util.HashSet<>(manifest.files().keySet());
        var portableNames = new java.util.HashSet<String>();
        for (String name : expected) {
            cancellation.check();
            try { net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireCanonical(name); }
            catch (IllegalArgumentException invalid) { throw new IOException("Invalid manifest path", invalid); }
            if (!portableNames.add(name.toLowerCase(java.util.Locale.ROOT)) || name.equals("manifest.json")) {
                throw new IOException("Conflicting manifest path");
            }
        }
        expected.add("manifest.json");
        try (var paths = Files.walk(root)) {
            var entries = paths.iterator();
            while (entries.hasNext()) {
                cancellation.check();
                Path path = entries.next();
                if (Files.isSymbolicLink(path)) throw new IOException("Symlink in template: " + path);
                if (Files.isRegularFile(path) && !expected.remove(net.methanium.veiled.hosting.catalogue.archive.PackagePaths.relative(root, path))) {
                    throw new IOException("Undeclared template file: " + path);
                }
            }
        }
        if (!expected.isEmpty()) throw new IOException("Missing template files: " + expected);
        for (var entry : manifest.files().entrySet()) {
            cancellation.check();
            Path path = net.methanium.veiled.hosting.catalogue.archive.PackagePaths.resolve(root, entry.getKey());
            FileDigest file = entry.getValue();
            if (file == null || file.size() < 0
                    || file.sha256() == null || !file.sha256().matches("[a-f0-9]{64}")
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != file.size()
                    || hashes && !digest(path, cancellation).equals(file.sha256())) {
                throw new IOException("Template integrity check failed: " + path);
            }
        }
    }

    private static TemplateManifest read(Path root) throws IOException {
        var json = net.methanium.veiled.hosting.catalogue.json.StrictJson.read(root.resolve("manifest.json"), 32 * 1024 * 1024);
        if (!json.keySet().equals(java.util.Set.of("templateId", "revision", "stemSourceId", "files"))) throw new IOException("Invalid manifest fields");
        net.methanium.veiled.hosting.catalogue.json.StrictJson.integer(json, "revision");
        var files = json.get("files");
        if (files == null || !files.isJsonObject()) throw new IOException("Invalid manifest inventory");
        for (var entry : files.getAsJsonObject().entrySet()) {
            if (!entry.getValue().isJsonObject()) throw new IOException("Invalid manifest digest");
            var digest = entry.getValue().getAsJsonObject();
            if (!digest.keySet().equals(java.util.Set.of("size", "sha256"))) throw new IOException("Invalid manifest digest fields");
            net.methanium.veiled.hosting.catalogue.json.StrictJson.integer(digest, "size");
        }
        try { return GSON.fromJson(json, TemplateManifest.class); }
        catch (RuntimeException invalid) { throw new IOException("Invalid template manifest", invalid); }
    }

    private static String digest(Path path, IoCancellation cancellation) throws IOException {
        cancellation.check();
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path)) {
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
