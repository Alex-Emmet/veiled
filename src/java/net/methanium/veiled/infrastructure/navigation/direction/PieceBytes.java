package net.methanium.veiled.infrastructure.navigation.direction;

import java.util.HexFormat;
import java.util.zip.DataFormatException;
import java.util.zip.Deflater;
import java.util.zip.Inflater;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

/** Hashes cover the raw bytes, so a different deflate version cannot change a piece's identity. */
public final class PieceBytes {
    public static final int MAX_RAW_BYTES = 16 << 20;

    private PieceBytes() {}

    public static String hash(byte[] raw) {
        return HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(raw));
    }

    public static byte[] compress(byte[] raw) {
        try (var deflater = new Deflater(Deflater.BEST_COMPRESSION)) {
            deflater.setInput(raw);
            deflater.finish();
            var buffer = new java.io.ByteArrayOutputStream(raw.length / 4 + 64);
            var block = new byte[8192];
            while (!deflater.finished()) buffer.write(block, 0, deflater.deflate(block));
            return buffer.toByteArray();
        }
    }

    public static byte[] expand(byte[] compressed, int rawBytes) throws DataFormatException {
        if (rawBytes < 0 || rawBytes > MAX_RAW_BYTES) throw new DataFormatException("Piece size out of range");
        try (var inflater = new Inflater()) {
            inflater.setInput(compressed);
            var raw = new byte[rawBytes];
            int count = 0;
            while (count < rawBytes) {
                int read = inflater.inflate(raw, count, rawBytes - count);
                if (read == 0) throw new DataFormatException("Truncated piece");
                count += read;
            }
            if (inflater.inflate(new byte[1]) != 0 || !inflater.finished()) throw new DataFormatException("Oversized piece");
            return raw;
        }
    }
}
