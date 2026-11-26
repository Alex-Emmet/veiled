package net.methanium.veiled.client.photography;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.RenderingHints;
import java.awt.image.BufferedImage;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import net.methanium.veiled.client.item.CameraCaptureRenderer;
import net.methanium.veiled.client.item.CameraFlashEffect;
import net.methanium.veiled.client.item.CameraProjection;

final class CameraFramePreparer {
    static final int WIDTH = 640;
    static final int HEIGHT = 360;
    private static final long OUTPUT_BYTES = (long) WIDTH * HEIGHT * 8;
    private static final long PIXEL_BUDGET = Math.max(0,
        Long.getLong("veiled.photo.captureBytes", 256L * 1024 * 1024));
    private static final AtomicLong reserved = new AtomicLong();

    private CameraFramePreparer() {}

    static Lease tryReserve(int width, int height, int textureBytesPerPixel) {
        if (width <= 0 || height <= 0 || textureBytesPerPixel <= 0) return null;
        long pixels = (long) width * height;
        long bytesPerPixel = textureBytesPerPixel + 8L;
        if (pixels > Integer.MAX_VALUE / textureBytesPerPixel || pixels > PIXEL_BUDGET / bytesPerPixel) return null;

        return tryReserve(pixels * bytesPerPixel);
    }

    static Lease tryReserveOutput() {
        return tryReserve(OUTPUT_BYTES);
    }

    private static Lease tryReserve(long bytes) {
        for (long before = reserved.get(); bytes <= PIXEL_BUDGET - before; before = reserved.get()) {
            if (reserved.compareAndSet(before, before + bytes)) return new Lease(bytes);
        }
        return null;
    }

    static final class Lease implements AutoCloseable {
        private final long bytes;
        private final AtomicBoolean released = new AtomicBoolean();

        private Lease(long bytes) { this.bytes = bytes; }

        @Override public void close() {
            if (released.compareAndSet(false, true)) reserved.addAndGet(-bytes);
        }
    }

    static int[] prepare(NativeImage image, double focalLength, boolean flash) {
        int width = image.getWidth();
        int height = image.getHeight();
        var crop = CameraProjection.centeredCrop(width, height, WIDTH, HEIGHT);
        double cropFactor = CameraCaptureRenderer.cropFactor(focalLength);
        double cropWidth = crop.width() / cropFactor;
        double cropHeight = crop.height() / cropFactor;
        double cropLeft = crop.x() + (crop.width() - cropWidth) / 2.0;
        double cropTop = crop.y() + (crop.height() - cropHeight) / 2.0;

        var source = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) source.setRGB(x, y, image.getPixel(x, y) & 0x00FFFFFF);
        }

        var resized = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
        var graphics = resized.createGraphics();
        try {
            graphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION, RenderingHints.VALUE_INTERPOLATION_BICUBIC);
            graphics.drawImage(source, 0, 0, WIDTH, HEIGHT, (int) Math.floor(cropLeft), (int) Math.floor(cropTop),
                (int) Math.ceil(cropLeft + cropWidth), (int) Math.ceil(cropTop + cropHeight), null);
        } finally {
            graphics.dispose();
        }

        int[] pixels = resized.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
        if (flash) CameraFlashEffect.illuminateInPlace(pixels);
        return pixels;
    }
}
