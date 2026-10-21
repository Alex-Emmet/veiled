package net.methanium.veiled.world;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.Map;
import java.util.TreeMap;

public record TemplateManifest(String templateId, long revision, String stemSourceId, Map<String, FileDigest> files) {
    private static final com.google.gson.Gson GSON = new com.google.gson.GsonBuilder().setPrettyPrinting().create();
    public record FileDigest(long size, String sha256) {}

    public static void write(Path root, String id, long revision, String stem) throws IOException {
        Map<String, FileDigest> files = new TreeMap<>();
        try (var paths = Files.walk(root)) {
            for (Path path : paths.filter(Files::isRegularFile).toList()) {
                files.put(root.relativize(path).toString(), new FileDigest(Files.size(path), digest(path)));
            }
        }
        Files.writeString(root.resolve("manifest.json"), GSON.toJson(new TemplateManifest(id, revision, stem, files)));
    }

    public static void validate(Path root, String id, long revision, boolean hashes) throws IOException {
        TemplateManifest manifest = GSON.fromJson(Files.readString(root.resolve("manifest.json")), TemplateManifest.class);
        if (manifest == null || !id.equals(manifest.templateId()) || revision != manifest.revision()
                || manifest.stemSourceId() == null || !manifest.stemSourceId().matches("[a-z0-9_.-]+:[a-z0-9/._-]+")
                || !manifest.stemSourceId().equals(Files.readString(root.resolve("stem")).trim())
                || manifest.files() == null || !manifest.files().containsKey("stem")
                || !Files.isDirectory(root.resolve("dimension/region"))) {
            throw new IOException("Invalid template manifest: " + root);
        }
        var expected = new java.util.HashSet<>(manifest.files().keySet());
        expected.add("manifest.json");
        try (var paths = Files.walk(root)) {
            for (Path path : paths.toList()) {
                if (Files.isSymbolicLink(path)) throw new IOException("Symlink in template: " + path);
                if (Files.isRegularFile(path) && !expected.remove(root.relativize(path).toString())) {
                    throw new IOException("Undeclared template file: " + path);
                }
            }
        }
        if (!expected.isEmpty()) throw new IOException("Missing template files: " + expected);
        for (var entry : manifest.files().entrySet()) {
            Path relative = Path.of(entry.getKey());
            Path path = root.resolve(relative).normalize();
            FileDigest file = entry.getValue();
            if (relative.isAbsolute() || !path.startsWith(root.normalize()) || file == null || file.size() < 0
                    || file.sha256() == null || !file.sha256().matches("[a-f0-9]{64}")
                    || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS) || Files.size(path) != file.size()
                    || hashes && !digest(path).equals(file.sha256())) {
                throw new IOException("Template integrity check failed: " + path);
            }
        }
    }

    private static String digest(Path path) throws IOException {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            try (var input = Files.newInputStream(path)) {
                byte[] buffer = new byte[64 * 1024];
                int read;
                while ((read = input.read(buffer)) != -1) digest.update(buffer, 0, read);
            }
            return HexFormat.of().formatHex(digest.digest());
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }
}
