package net.methanium.veiled.hosting.catalogue.panorama;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackagePaths;

import java.io.*;
import java.nio.file.*;
import java.util.*;
import java.util.zip.CRC32;
import javax.imageio.ImageIO;

/** Bounded shared media validation for authoring, package installation, and catalogue publication. */
public final class PanoramaValidator {
    private PanoramaValidator() {}

    public static PanoramaManifest validate(Path root, String digest) throws IOException {
        PackagePaths.requireHash(digest);
        if (Files.isSymbolicLink(root)) throw new IOException("Symlink in panorama");
        Path manifestPath = root.resolve("manifest.json");
        if (!Files.isRegularFile(manifestPath, LinkOption.NOFOLLOW_LINKS)
                || Files.size(manifestPath) > PanoramaLimits.MAX_MANIFEST_BYTES) throw new IOException("Panorama manifest unavailable or oversized");
        byte[] bytes;
        try (var input = Files.newInputStream(manifestPath)) { bytes = input.readNBytes(PanoramaLimits.MAX_MANIFEST_BYTES + 1); }
        var manifest = PanoramaManifestCodec.decode(bytes);
        if (!PackageHashes.sha256(bytes).equals(digest) || !Arrays.equals(bytes, PanoramaManifestCodec.encode(manifest)))
            throw new IOException("Noncanonical panorama manifest or identity mismatch");
        long total = bytes.length;
        var expected = new HashSet<String>(); expected.add("manifest.json");
        for (var face : manifest.faces()) {
            expected.add(face.path());
            total = Math.addExact(total, face.bytes());
            if (total > PanoramaLimits.MAX_ASSET_BYTES) throw new IOException("Panorama asset byte limit");
        }
        try (var entries = Files.walk(root)) {
            for (var entry : (Iterable<Path>) entries::iterator) {
                if (Files.isSymbolicLink(entry)) throw new IOException("Symlink in panorama");
                if (entry.equals(root) || entry.equals(root.resolve("faces")) && Files.isDirectory(entry, LinkOption.NOFOLLOW_LINKS)) continue;
                if (!Files.isRegularFile(entry, LinkOption.NOFOLLOW_LINKS) || !expected.remove(PackagePaths.relative(root, entry)))
                    throw new IOException("Unexpected panorama entry");
            }
        }
        if (!expected.isEmpty()) throw new IOException("Missing panorama files");
        for (var face : manifest.faces()) {
            Path path = root.resolve(face.path());
            if (Files.size(path) != face.bytes() || !PackageHashes.sha256(path).equals(face.sha256())) throw new IOException("Panorama face integrity mismatch");
            validatePng(path, manifest.edge());
        }
        return manifest;
    }

    public static void validatePng(Path path, int edge) throws IOException {
        requirePngStructure(path, edge);
        try (var input = ImageIO.createImageInputStream(path.toFile())) {
            if (input == null) throw new IOException("Cannot open panorama image");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("No PNG decoder");
            var reader = readers.next();
            try {
                if (!reader.getFormatName().equalsIgnoreCase("png")) throw new IOException("Unexpected image encoding");
                reader.setInput(input, true, true);
                if (reader.getWidth(0) != edge || reader.getHeight(0) != edge) throw new IOException("Panorama dimensions mismatch");
                var image = reader.read(0);
                if (image == null) throw new IOException("Panorama decode failed");
                try {
                    if (image.getWidth() != edge || image.getHeight() != edge) throw new IOException("Panorama dimensions mismatch");
                } finally { image.flush(); }
            } finally { reader.dispose(); }
        }
    }

    private static void requirePngStructure(Path path, int edge) throws IOException {
        long remaining = Files.size(path);
        if (remaining > PanoramaLimits.MAX_FACE_BYTES || remaining < 57) throw new IOException("PNG byte limit");
        try (var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(path)))) {
            if (input.readLong() != 0x89504e470d0a1a0aL) throw new IOException("Invalid PNG signature");
            remaining -= 8;
            boolean header = false, data = false, endedData = false, palette = false;
            byte[] buffer = new byte[64 * 1024];
            while (remaining >= 12) {
                long length = Integer.toUnsignedLong(input.readInt());
                byte[] typeBytes = input.readNBytes(4);
                if (typeBytes.length != 4 || length > remaining - 12) throw new IOException("Invalid PNG chunk length");
                String type = new String(typeBytes, java.nio.charset.StandardCharsets.US_ASCII);
                if (!type.matches("[A-Za-z]{4}") || (typeBytes[2] & 32) != 0) throw new IOException("Invalid PNG chunk type");
                if (!header && !type.equals("IHDR")) throw new IOException("Missing PNG header");
                if (Set.of("acTL", "fcTL", "fdAT").contains(type)) throw new IOException("Animated PNG is unsupported");
                var crc = new CRC32(); crc.update(typeBytes);
                if (type.equals("IHDR")) {
                    if (header || length != 13) throw new IOException("Invalid PNG header");
                    byte[] ihdr = input.readNBytes(13); if (ihdr.length != 13) throw new EOFException(); crc.update(ihdr);
                    var fields = java.nio.ByteBuffer.wrap(ihdr);
                    if (fields.getInt() != edge || fields.getInt() != edge || fields.get() != 8
                            || !Set.of((byte) 2, (byte) 6).contains(fields.get()) || fields.get() != 0 || fields.get() != 0 || fields.get() != 0)
                        throw new IOException("Unsupported PNG dimensions or encoding");
                    header = true;
                } else {
                    if (type.equals("IDAT")) {
                        if (endedData) throw new IOException("Noncontiguous PNG image data");
                        data = true;
                    } else if (data) endedData = true;
                    if (type.equals("PLTE")) {
                        if (palette || data || length == 0 || length > 768 || length % 3 != 0) throw new IOException("Invalid PNG palette");
                        palette = true;
                    } else if ((typeBytes[0] & 32) == 0 && !type.equals("IDAT") && !type.equals("IEND")) throw new IOException("Unknown critical PNG chunk");
                    if (type.equals("IEND") && (!data || length != 0 || remaining != 12)) throw new IOException("Invalid PNG end or trailing data");
                    long unread = length;
                    while (unread > 0) {
                        int count = input.read(buffer, 0, (int) Math.min(buffer.length, unread));
                        if (count < 0) throw new EOFException(); crc.update(buffer, 0, count); unread -= count;
                    }
                }
                if (Integer.toUnsignedLong(input.readInt()) != crc.getValue()) throw new IOException("PNG chunk CRC mismatch");
                remaining -= length + 12;
                if (type.equals("IEND")) {
                    if (input.read() != -1) throw new IOException("Trailing PNG data");
                    return;
                }
            }
            throw new IOException("Truncated PNG stream");
        }
    }
}
