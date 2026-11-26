package net.methanium.veiled.hosting.catalogue.archive;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.DigestOutputStream;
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

    public static byte[] merkleLeaf(byte[] value) {
        var digest = sha256Digest();
        digest.update((byte) 0);
        return digest.digest(value);
    }

    public static byte[] merkleBranch(byte[] left, byte[] right) {
        var digest = sha256Digest();
        digest.update((byte) 1);
        digest.update(left);
        return digest.digest(right);
    }

    public record Content(long byteLength, String sha256) {}

    @FunctionalInterface
    public interface Checkpoint { void check() throws IOException; }

    public static Content inspect(InputStream input, Checkpoint checkpoint) throws IOException {
        var digest = sha256Digest();
        var discarded = new DigestOutputStream(OutputStream.nullOutputStream(), digest);
        long bytes = copy(input, discarded, checkpoint);
        return new Content(bytes, HexFormat.of().formatHex(digest.digest()));
    }

    static long copy(InputStream input, OutputStream output, Checkpoint checkpoint) throws IOException {
        long bytes = 0;
        byte[] buffer = new byte[64 * 1024];
        for (int count; (count = input.read(buffer)) != -1;) {
            checkpoint.check();
            if (count > Long.MAX_VALUE - bytes) throw new IOException("Package byte count overflow");
            output.write(buffer, 0, count);
            bytes += count;
        }
        return bytes;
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
