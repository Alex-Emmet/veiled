package net.methanium.veiled.client.recap;

import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.Objects;

/** One bounded, connection-owned transfer. All methods run on the client thread. */
public final class RecapTransfer {
    private final Object key;
    private final long revision;
    private final long connectionGeneration;
    private final String hash;
    private final int totalBytes;
    private final int fragmentBytes;
    private final byte[][] fragments;
    private final long startedNanos;
    private final long timeoutNanos;
    private int received;
    private boolean failed;

    public RecapTransfer(Object key, long revision, long connectionGeneration, String hash,
            int count, int totalBytes, int maxFragments, int fragmentBytes, int maxTotalBytes,
            long startedNanos, long timeoutNanos) {
        this.key = Objects.requireNonNull(key);
        if (revision < 0 || hash == null || !hash.matches("[0-9a-f]{64}")
                || count <= 0 || maxFragments <= 0 || count > maxFragments
                || fragmentBytes <= 0 || totalBytes <= 0 || maxTotalBytes <= 0
                || totalBytes > maxTotalBytes || timeoutNanos <= 0
                || ((long) totalBytes + fragmentBytes - 1) / fragmentBytes != count) {
            throw new IllegalArgumentException("Invalid recap manifest");
        }
        this.revision = revision;
        this.connectionGeneration = connectionGeneration;
        this.hash = hash;
        this.totalBytes = totalBytes;
        this.fragmentBytes = fragmentBytes;
        this.fragments = new byte[count][];
        this.startedNanos = startedNanos;
        this.timeoutNanos = timeoutNanos;
    }

    public boolean expired(long nowNanos, long generation) {
        return failed || generation != connectionGeneration || nowNanos - startedNanos >= timeoutNanos;
    }

    public boolean matchesHash(String candidate) { return hash.equals(candidate); }

    /** Returns the verified bytes when complete, otherwise null. */
    public byte[] accept(Object key, long revision, String hash, int index, byte[] bytes,
            long nowNanos, long generation) {
        if (expired(nowNanos, generation)) throw new IllegalStateException("Recap transfer expired");
        if (!this.key.equals(key) || this.revision != revision || !this.hash.equals(hash)) {
            throw new IllegalArgumentException("Unexpected recap fragment");
        }
        int expected = index == fragments.length - 1
            ? totalBytes - index * fragmentBytes : fragmentBytes;
        if (index < 0 || index >= fragments.length || bytes == null || bytes.length != expected) {
            failed = true;
            throw new IllegalArgumentException("Invalid recap fragment");
        }
        if (fragments[index] != null) {
            if (!Arrays.equals(fragments[index], bytes)) {
                failed = true;
                throw new IllegalArgumentException("Conflicting recap fragment");
            }
        } else {
            fragments[index] = bytes.clone();
            received++;
        }
        if (received != fragments.length) return null;
        byte[] result = new byte[totalBytes];
        int offset = 0;
        for (byte[] fragment : fragments) {
            System.arraycopy(fragment, 0, result, offset, fragment.length);
            offset += fragment.length;
        }
        try {
            if (!HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(result)).equals(hash)) {
                failed = true;
                throw new IllegalArgumentException("Recap hash mismatch");
            }
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
        return result;
    }
}
