package net.methanium.veiled.client;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;

public final class ClientPhotographCapture {
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final int MAX_SOURCE_PIXELS = 8_000_000;
    private static final ThreadPoolExecutor ENCODER = new ThreadPoolExecutor(1, 1, 0L,
        TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2), task -> {
            Thread thread = new Thread(task, "Veiled photograph encoder");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());

    private ClientPhotographCapture() {}

    public static void capture(CameraExposurePayload payload) {
        var client = net.minecraft.client.Minecraft.getInstance();
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(payload.matchId())) return;
        try {
            net.minecraft.client.Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                try (image) {
                    int width = image.getWidth();
                    int height = image.getHeight();
                    if (width <= 0 || height <= 0 || (long) width * height > MAX_SOURCE_PIXELS) {
                        cancel(payload, "screen.veiled.camera.capture_failed");
                        return;
                    }
                    int[] pixels = new int[width * height];
                    for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                        int pixel = image.getPixel(x, y);
                        pixels[y * width + x] = ((pixel & 255) << 16) | (((pixel >>> 8) & 255) << 8)
                            | ((pixel >>> 16) & 255);
                    }
                    ENCODER.execute(() -> encodeAndUpload(payload, width, height, pixels));
                } catch (Exception failure) {
                    cancel(payload, "screen.veiled.camera.capture_failed");
                }
            });
        } catch (RuntimeException failure) {
            cancel(payload, "screen.veiled.camera.capture_failed");
        }
    }

    private static void encodeAndUpload(CameraExposurePayload payload, int sourceWidth, int sourceHeight, int[] pixels) {
        try {
            BufferedImage frame = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            double cropFactor = net.methanium.veiled.client.item.CameraCaptureRenderer.cropFactor(payload.focalLengthMm());
            double cropWidth = Math.min(sourceWidth, sourceHeight * (WIDTH / (double) HEIGHT)) / cropFactor;
            double cropHeight = cropWidth * HEIGHT / WIDTH;
            double cropLeft = (sourceWidth - cropWidth) / 2.0;
            double cropTop = (sourceHeight - cropHeight) / 2.0;
            for (int y = 0; y < HEIGHT; y++) for (int x = 0; x < WIDTH; x++) {
                int sourceX = Math.min(sourceWidth - 1, (int) (cropLeft + (x + 0.5) * cropWidth / WIDTH));
                int sourceY = Math.min(sourceHeight - 1, (int) (cropTop + (y + 0.5) * cropHeight / HEIGHT));
                frame.setRGB(x, y, pixels[sourceY * sourceWidth + sourceX]);
            }
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            ImageIO.write(frame, "jpg", bytes);
            if (bytes.size() > UploadPhotographPayload.MAX_BYTES) {
                cancel(payload, "screen.veiled.camera.image_too_large");
                return;
            }
            Minecraft.getInstance().execute(() -> {
                if (Minecraft.getInstance().getConnection() != null) {
                    ClientPlayNetworking.send(new UploadPhotographPayload(payload.matchId(), payload.exposureId(),
                        bytes.toByteArray()));
                }
            });
        } catch (IOException | RuntimeException failure) {
            cancel(payload, "screen.veiled.camera.capture_failed");
        }
    }

    private static void cancel(CameraExposurePayload payload, String message) {
        Minecraft.getInstance().execute(() -> {
            if (Minecraft.getInstance().getConnection() != null) {
                ClientPlayNetworking.send(new CancelCameraExposurePayload(payload.matchId(), payload.exposureId()));
            }
            viewClientMessage(message);
        });
    }

    public static void viewClientMessage(String translationKey) {
        var client = net.minecraft.client.Minecraft.getInstance();
        if (client.player != null) client.player.sendSystemMessage(net.minecraft.network.chat.Component.translatable(translationKey));
    }
}
