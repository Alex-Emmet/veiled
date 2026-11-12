package net.methanium.veiled.client.photography;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import javax.imageio.stream.MemoryCacheImageInputStream;

public final class PhotoDecoder {
    private PhotoDecoder() {}

    public record Pixels(int[] argb) {
        public int width() { return 640; }
        public int height() { return 360; }
        public int pixel(int x, int y) { return argb[y * width() + x]; }
    }

    public static Pixels decode(byte[] bytes) throws IOException {
        try (var input = new MemoryCacheImageInputStream(new ByteArrayInputStream(bytes))) {
            var readers = ImageIO.getImageReaders(input);
            if (!readers.hasNext()) throw new IOException("Unsupported photograph image");
            var reader = readers.next();
            java.awt.image.BufferedImage image = null;
            try {
                if (!reader.getFormatName().equalsIgnoreCase("JPEG")) throw new IOException("Expected JPEG photograph");
                reader.setInput(input, true, true);
                if (reader.getWidth(0) != 640 || reader.getHeight(0) != 360) throw new IOException("Unexpected photograph dimensions");
                image = reader.read(0);
                if (image == null || image.getWidth() != 640 || image.getHeight() != 360) throw new IOException("Invalid photograph image");
                return new Pixels(image.getRGB(0, 0, 640, 360, null, 0, 640));
            } finally {
                if (image != null) image.flush();
                reader.dispose();
            }
        }
    }
}
