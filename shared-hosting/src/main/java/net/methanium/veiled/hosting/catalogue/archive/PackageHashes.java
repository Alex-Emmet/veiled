package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.HexFormat;

public final class PackageHashes {
    private PackageHashes() {}

    public static MessageDigest sha256Digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static String sha256(byte[] bytes) {
        return HexFormat.of().formatHex(sha256Digest().digest(bytes));
    }

    public record Content(long byteLength, String sha256) {}

    @FunctionalInterface
    public interface Checkpoint { void check() throws IOException; }

    public static Content inspect(InputStream input, Checkpoint checkpoint) throws IOException {
        var digest = sha256Digest();
        long bytes = 0;
        byte[] buffer = new byte[64 * 1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            checkpoint.check();
            digest.update(buffer, 0, count);
            bytes += count;
        }
        return new Content(bytes, HexFormat.of().formatHex(digest.digest()));
    }

    public static String sha256(Path file) throws IOException {
        var digest = sha256Digest();
        try (var input = Files.newInputStream(file)) {
            byte[] buffer = new byte[64 * 1024];
            int read;
            while ((read = input.read(buffer)) != -1) {
                if (Thread.currentThread().isInterrupted()) throw new java.io.InterruptedIOException("Package hashing cancelled");
                digest.update(buffer, 0, read);
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
