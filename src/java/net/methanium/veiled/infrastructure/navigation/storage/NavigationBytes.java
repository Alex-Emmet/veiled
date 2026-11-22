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
import net.methanium.veiled.infrastructure.world.storage.CancellationInputStream;

public final class NavigationBytes implements AutoCloseable {
    private byte[] bytes;
    private String hash;
    private NavigationAdmission.Reservation reservation;

    private NavigationBytes(byte[] bytes, NavigationAdmission.Reservation reservation) {
        this.bytes = bytes;
        this.reservation = reservation;
    }

    public static NavigationBytes copyOf(byte[] bytes, NavigationAdmission admission, Runnable evictOptional) throws IOException {
        try (var buffer = allocate(bytes.length, admission, evictOptional)) {
            buffer.copy(0, bytes);
            return buffer.seal();
        }
    }

    public static NavigationBytes read(Path path, NavigationAdmission admission, Runnable evictOptional) throws IOException {
        return read(path, admission, evictOptional, () -> {});
    }

    static NavigationBytes read(Path path, NavigationAdmission admission, Runnable evictOptional,
            Runnable checkpoint) throws IOException {
        checkpoint.run();
        Buffer buffer = null;
        try {
            try (var file = FileChannel.open(path)) {
                long length = file.size();
                if (length > NavigationArtifactCodec.MAX_BYTES)
                    throw new InvalidNavigationArtifactException("Navigation file exceeds size limit");
                buffer = allocate((int) length, admission, evictOptional);
                var input = new CancellationInputStream(Channels.newInputStream(file), checkpoint);
                if (input.readNBytes(buffer.bytes, 0, buffer.bytes.length) != length || input.read() != -1)
                    throw new IOException("Navigation file size changed during read");
            }
            return buffer.seal();
        } finally {
            if (buffer != null) buffer.close();
        }
    }

    public static Buffer allocate(int length, NavigationAdmission admission, Runnable evictOptional) throws IOException {
        if (length <= 0 || length > NavigationArtifactCodec.MAX_BYTES)
            throw new InvalidNavigationArtifactException("Invalid navigation artifact length");
        var reservation = admission.reserve(NavigationAdmission.Kind.ENCODED, length, evictOptional);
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

    String hash(Runnable checkpoint) {
        if (hash == null) hash = HexFormat.of().formatHex(digest(bytes, bytes.length, checkpoint));
        return hash;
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
        // Pass a read-only view so filesystem providers cannot mutate the backing bytes.
        try (var file = FileChannel.open(path, java.nio.file.StandardOpenOption.CREATE,
                java.nio.file.StandardOpenOption.TRUNCATE_EXISTING, java.nio.file.StandardOpenOption.WRITE)) {
            var source = java.nio.ByteBuffer.wrap(bytes).asReadOnlyBuffer();
            while (source.hasRemaining()) file.write(source);
        }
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
        private NavigationAdmission.Reservation reservation;

        private Buffer(byte[] bytes, NavigationAdmission.Reservation reservation) {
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
