package net.methanium.veiled.server.photography;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.UUID;
import javax.imageio.ImageIO;
import javax.imageio.ImageReader;
import javax.imageio.stream.ImageInputStream;
import net.methanium.veiled.game.items.photography.FilmState;
import net.methanium.veiled.game.items.photography.PhotographRepository;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.persistence.h2.H2PhotographRepository;

public final class PhotographStore implements PhotographRepository {
    public static final int MAX_COMPRESSED_BYTES = 256 * 1024;
    public static final int WIDTH = 640;
    public static final int HEIGHT = 360;
    private final H2PhotographRepository repository;
    private final UUID matchId;

    public PhotographStore(H2PhotographRepository repository, UUID matchId) {
        this.repository = repository;
        this.matchId = matchId;
    }

    @Override
    public PhotographRepository.StoredPhoto persist(UUID photoId, byte[] submitted, FilmState.Type filmType) throws IOException {
        return persist(photoId, null, submitted, filmType);
    }

    @Override
    public StoredPhoto persist(UUID photoId, UUID photographer, byte[] submitted, FilmState.Type filmType)
            throws IOException {
        if (submitted.length == 0 || submitted.length > MAX_COMPRESSED_BYTES) {
            throw new IllegalArgumentException("Photograph upload size is invalid");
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
        var blob = repository.publish(matchId, photoId, photographer, WIDTH, HEIGHT, bytes);
        return new StoredPhoto(blob.digest().hex(), Math.toIntExact(blob.byteLength()));
    }

    @Override
    public byte[] read(UUID photoId) throws IOException { return read(photoId, null); }

    byte[] read(UUID photoId, String expectedHash) throws IOException {
        try (var input = repository.open(matchId, photoId, expectedHash, WIDTH, HEIGHT, MAX_COMPRESSED_BYTES)) {
            byte[] image = input.readNBytes(MAX_COMPRESSED_BYTES + 1);
            if (image.length == 0 || image.length > MAX_COMPRESSED_BYTES
                    || expectedHash != null && !PackageHashes.sha256(image).equals(expectedHash)) {
                throw new IOException("Stored photograph differs from its recorded content " + photoId);
            }
            return image;
        }
    }

    public void importLegacy(Path directory) throws IOException {
        try (var entries = Files.newDirectoryStream(directory, "*.jpg")) {
            for (Path path : entries) {
                String name = path.getFileName().toString();
                UUID id;
                try {
                    id = UUID.fromString(name.substring(0, name.length() - 4));
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("Invalid legacy photograph filename " + path, invalid);
                }
                if (!name.equals(id + ".jpg") || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    throw new IOException("Invalid legacy photograph file " + path);
                }
                try (var input = Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS)) {
                    byte[] jpeg = input.readNBytes(MAX_COMPRESSED_BYTES + 1);
                    String hash = PackageHashes.sha256(jpeg);
                    if (!persist(id, jpeg, FilmState.Type.COLOR).contentHash().equals(hash)) {
                        throw new IOException("Legacy photograph differs from its imported content " + path);
                    }
                } catch (IllegalArgumentException invalid) {
                    throw new IOException("Invalid legacy photograph file " + path, invalid);
                }
            }
        }
    }

    @Override
    public void deleteAll() throws IOException { repository.discardMatch(matchId); }

    public void delete(UUID photoId) throws IOException { repository.discard(matchId, photoId); }

    private static BufferedImage decode(byte[] submitted) throws IOException {
        try (ImageInputStream input = ImageIO.createImageInputStream(new ByteArrayInputStream(submitted))) {
            if (input == null) throw new IllegalArgumentException("Photograph image is invalid");
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IllegalArgumentException("Photograph image is invalid");
            ImageReader reader = readers.next();
            try {
                if (!reader.getFormatName().equalsIgnoreCase("JPEG"))
                    throw new IllegalArgumentException("Photograph must be JPEG");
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
