package net.methanium.veiled.server.photography;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.util.HexFormat;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.PhotographRepository;

public final class PhotographStore implements PhotographRepository {
    public static final int MAX_COMPRESSED_BYTES = 256 * 1024;
    public static final int WIDTH = 640;
    public static final int HEIGHT = 360;
    private final Path directory;

    public PhotographStore(Path directory) { this.directory = directory; }

    @Override
    public PhotographRepository.StoredPhoto persist(UUID photoId, byte[] submitted, FilmState.Type filmType) throws IOException {
        if (submitted.length == 0 || submitted.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Photograph upload size is invalid");
        }
        Path target = directory.resolve(photoId + ".jpg");
        if (Files.exists(target)) {
            byte[] existing = Files.readAllBytes(target);
            return new PhotographRepository.StoredPhoto(hash(existing), existing.length);
        }
        BufferedImage decoded;
        try {
            decoded = decode(submitted);
        } catch (IOException invalidImage) {
            throw new IllegalArgumentException("Photograph JPEG could not be decoded", invalidImage);
        }
        byte[] bytes;
        if (filmType == FilmState.Type.BLACK_AND_WHITE) {
            ByteArrayOutputStream encoded = new ByteArrayOutputStream();
            if (!ImageIO.write(grayscale(decoded), "jpg", encoded)) {
                throw new IOException("JPEG encoder is unavailable");
            }
            bytes = encoded.toByteArray();
        } else {
            bytes = submitted.clone();
        }
        if (bytes.length > MAX_COMPRESSED_BYTES) throw new IllegalArgumentException("Stored photograph exceeds size limit");
        Files.createDirectories(directory);
        Path temporary = Files.createTempFile(directory, photoId.toString(), ".tmp");
        try {
            Files.write(temporary, bytes);
            try {
                Files.move(temporary, target, StandardCopyOption.ATOMIC_MOVE);
            } catch (AtomicMoveNotSupportedException unsupported) {
                Files.move(temporary, target);
            }
        } finally {
            Files.deleteIfExists(temporary);
        }
        return new PhotographRepository.StoredPhoto(hash(bytes), bytes.length);
    }

    @Override
    public byte[] read(UUID photoId) throws IOException {
        byte[] bytes = Files.readAllBytes(directory.resolve(photoId + ".jpg"));
        if (bytes.length == 0 || bytes.length > MAX_COMPRESSED_BYTES) {
            throw new IOException("Stored photograph has an invalid size");
        }
        return bytes;
    }

    @Override
    public void deleteAll() throws IOException {
        if (!Files.exists(directory)) return;
        try (var paths = Files.walk(directory)) {
            for (Path path : paths.sorted(java.util.Comparator.reverseOrder()).toList()) {
                Files.deleteIfExists(path);
            }
        }
    }

    public void delete(UUID photoId) throws IOException { Files.deleteIfExists(directory.resolve(photoId + ".jpg")); }

    private static String hash(byte[] bytes) {
        try {
            return HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(bytes));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new IllegalStateException("SHA-256 is unavailable", impossible);
        }
    }

    private static BufferedImage decode(byte[] submitted) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(submitted))) {
            if (input == null) throw new IllegalArgumentException("Photograph image is invalid");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Photograph image is invalid");
            ImageReader reader = readers.next();
            try {
                reader.setInput(input, true, true);
                if (reader.getWidth(0) != WIDTH || reader.getHeight(0) != HEIGHT) {
                    throw new IllegalArgumentException("Photograph must be 640x360 pixels");
                }
                BufferedImage image = reader.read(0);
                if (image == null) throw new IllegalArgumentException("Photograph image is invalid");
                return image;
            } finally {
                reader.dispose();
            }
        }
    }

    private static BufferedImage grayscale(BufferedImage source) {
        BufferedImage grayscale = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
            int rgb = source.getRGB(x, y);
            int red = (rgb >>> 16) & 0xFF;
            int green = (rgb >>> 8) & 0xFF;
            int blue = rgb & 0xFF;
            int gray = (int) Math.round(0.299 * red + 0.587 * green + 0.114 * blue);
            grayscale.setRGB(x, y, (gray << 16) | (gray << 8) | gray);
        }
        return grayscale;
    }

}
