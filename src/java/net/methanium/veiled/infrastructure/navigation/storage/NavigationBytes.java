package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.Arrays;
import java.util.HexFormat;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;

public final class NavigationBytes implements AutoCloseable {
    private byte[] bytes;
    private String hash;
    private NavigationAccounting.Charge reservation;

    private NavigationBytes(byte[] bytes, NavigationAccounting.Charge reservation) {
        this.bytes = bytes;
        this.reservation = reservation;
    }

    public static NavigationBytes copyOf(byte[] bytes, NavigationAccounting accounting) throws IOException {
        try (var buffer = allocate(bytes.length, accounting)) {
            buffer.copy(0, bytes);
            return buffer.seal();
        }
    }

    public static NavigationBytes read(Path path, NavigationAccounting accounting) throws IOException {
        return read(path, accounting, () -> {});
    }

    public static NavigationBytes read(Path path, NavigationAccounting accounting,
            Runnable checkpoint) throws IOException {
        try (var file = FileChannel.open(path)) {
            return read(file, accounting, checkpoint);
        }
    }

    public static NavigationBytes read(FileChannel file, NavigationAccounting accounting, Runnable checkpoint) throws IOException {
        return read(file, accounting, checkpoint, Long.MAX_VALUE);
    }

    public static NavigationBytes read(FileChannel file, NavigationAccounting accounting, Runnable checkpoint, long encodedLimit)
            throws IOException {
        checkpoint.run();
        long length = file.size();
        if (length > NavigationArtifactCodec.MAX_BYTES)
            throw new InvalidNavigationArtifactException("Navigation file exceeds size limit");

        try (var buffer = allocate((int) length, accounting, encodedLimit)) {
            var input = new CancellationInputStream(Channels.newInputStream(file), checkpoint);
            if (input.readNBytes(buffer.bytes, 0, buffer.bytes.length) != length || input.read() != -1)
                throw new IOException("Navigation file size changed during read");
            return buffer.seal();
        }
    }

    public static Buffer allocate(int length, NavigationAccounting accounting) throws IOException {
        return allocate(length, accounting, Long.MAX_VALUE);
    }

    public static Buffer allocate(int length, NavigationAccounting accounting, long encodedLimit) throws IOException {
        if (length <= 0 || length > NavigationArtifactCodec.MAX_BYTES)
            throw new InvalidNavigationArtifactException("Invalid navigation artifact length");
        var reservation = accounting.retainEncoded(length, encodedLimit);
        try {
            return new Buffer(new byte[length], reservation);
        } catch (Throwable failure) {
            reservation.close();
            throw failure;
        }
    }

    public int length() { return bytes.length; }

    public String hash() {
        return hash(() -> {});
    }

    public String hash(Runnable checkpoint) {
        checkpoint.run();
        if (hash == null) hash = contentHash(bytes, checkpoint);
        return hash;
    }

    public static String contentHash(byte[] bytes, Runnable checkpoint) {
        return HexFormat.of().formatHex(digest(bytes, bytes.length, checkpoint));
    }

    boolean checksumMatches(Runnable checkpoint) {
        int length = bytes.length - 32;
        return length > 0 && MessageDigest.isEqual(digest(bytes, length, checkpoint), copy(length, 32));
    }

    ByteArrayInputStream payload() {
        return new ByteArrayInputStream(bytes, 0, bytes.length - 32);
    }

    public byte[] copy(int offset, int length) {
        java.util.Objects.checkFromIndexSize(offset, length, bytes.length);
        return Arrays.copyOfRange(bytes, offset, offset + length);
    }

    public void write(Path path) throws IOException {
        write(path, () -> {});
    }

    public void write(Path path, Runnable checkpoint) throws IOException {
        checkpoint.run();
        try (var file = FileChannel.open(path, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.StandardOpenOption.WRITE)) {
            write(file, checkpoint);
        }
    }

    public void write(FileChannel file, Runnable checkpoint) throws IOException {
        var source = java.nio.ByteBuffer.wrap(bytes).asReadOnlyBuffer();
        while (source.hasRemaining()) {
            checkpoint.run();
            source.limit(source.position() + Math.min(source.remaining(), 65536));
            while (source.hasRemaining()) file.write(source);
            source.limit(source.capacity());
        }
        checkpoint.run();
    }

    static byte[] digest(byte[] bytes, int length) {
        return digest(bytes, length, () -> {});
    }

    private static byte[] digest(byte[] bytes, int length, Runnable checkpoint) {
        try {
            var digest = MessageDigest.getInstance("SHA-256");
            for (int offset = 0; offset < length; offset += 65536) {
                checkpoint.run();
                digest.update(bytes, offset, Math.min(length - offset, 65536));
            }
            checkpoint.run();
            return digest.digest();
        } catch (NoSuchAlgorithmException failure) {
            throw new IllegalStateException(failure);
        }
    }

    NavigationBytes move() {
        if (reservation == null) throw new IllegalStateException("Navigation bytes already released");
        var moved = new NavigationBytes(bytes, reservation);
        moved.hash = hash;
        bytes = null;
        reservation = null;
        return moved;
    }

    @Override
    public void close() {
        bytes = null;
        if (reservation != null) reservation.close();
        reservation = null;
    }

    public static final class Buffer implements AutoCloseable {
        private byte[] bytes;
        private NavigationAccounting.Charge reservation;

        private Buffer(byte[] bytes, NavigationAccounting.Charge reservation) {
            this.bytes = bytes;
            this.reservation = reservation;
        }

        public void copy(int offset, byte[] fragment) {
            System.arraycopy(fragment, 0, bytes, offset, fragment.length);
        }

        public boolean matches(int offset, byte[] fragment) {
            return Arrays.equals(bytes, offset, offset + fragment.length, fragment, 0, fragment.length);
        }

        public NavigationBytes seal() {
            if (reservation == null) throw new IllegalStateException("Navigation buffer already released");
            var encoded = new NavigationBytes(bytes, reservation);
            bytes = null;
            reservation = null;
            return encoded;
        }

        @Override
        public void close() {
            if (reservation != null) reservation.close();
            bytes = null;
            reservation = null;
        }
    }
}
