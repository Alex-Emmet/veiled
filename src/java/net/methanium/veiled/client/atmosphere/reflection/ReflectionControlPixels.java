package net.methanium.veiled.client.atmosphere.reflection;

import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;

public final class ReflectionControlPixels {
    private ReflectionControlPixels() {}

    public static void writeMips(int width, int height, int[] control, int[] base, float[] atlas,
            int rowWidth, int y) {
        int x = 0;
        var source = new float[width * height * 4];
        for (int pixel = 0; pixel < control.length; pixel++) {
            if ((base[pixel] >>> 24) == 0) continue;
            float strength = ((control[pixel] >>> 16) & 255) / 255f;
            float blur = (control[pixel] & 255) / 255f;
            int offset = pixel * 4;
            if (blur == 0) {
                source[offset] = strength;
            } else {
                source[offset + 1] = strength;
                source[offset + 2] = strength * blur * blur;
            }
        }

        while (true) {
            for (int row = 0; row < height; row++) {
                System.arraycopy(source, row * width * 4, atlas, ((y + row) * rowWidth + x) * 4, width * 4);
            }
            if (width == 1 && height == 1) return;

            int nextWidth = Math.max(1, width / 2);
            int nextHeight = Math.max(1, height / 2);
            var next = new float[nextWidth * nextHeight * 4];
            for (int row = 0; row < nextHeight; row++) {
                for (int column = 0; column < nextWidth; column++) {
                    int top = 2 * row * width;
                    int bottom = Math.min(2 * row + 1, height - 1) * width;
                    int left = column * 2;
                    int right = Math.min(left + 1, width - 1);
                    for (int channel = 0; channel < 3; channel++) {
                        next[(row * nextWidth + column) * 4 + channel] = 0.25f * (
                            source[(top + left) * 4 + channel] + source[(top + right) * 4 + channel]
                                + source[(bottom + left) * 4 + channel] + source[(bottom + right) * 4 + channel]);
                    }
                }
            }
            x += width;
            width = nextWidth;
            height = nextHeight;
            source = next;
        }
    }

    public static String identity(int[] pixels) {
        var digest = PackageHashes.sha256Digest();
        for (int pixel : pixels) {
            digest.update((byte) (pixel >>> 24));
            digest.update((byte) (pixel >>> 16));
            digest.update((byte) (pixel >>> 8));
            digest.update((byte) pixel);
        }
        return HexFormat.of().formatHex(digest.digest());
    }
}
