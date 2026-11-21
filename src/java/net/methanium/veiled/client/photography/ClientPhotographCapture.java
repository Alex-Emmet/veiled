package net.methanium.veiled.client.photography;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.awt.Graphics2D;
import java.awt.RenderingHints;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;

public final class ClientPhotographCapture {
    private static final int WIDTH = 640;
    private static final int HEIGHT = 360;
    private static final ThreadPoolExecutor ENCODER = new ThreadPoolExecutor(1, 1, 0L,
        TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2), task -> {
            Thread thread = new Thread(task, "Veiled photograph encoder");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private static final java.util.Map<java.util.UUID, CapturedFrame> FRAMES = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID, CameraExposurePayload> GRANTS = new java.util.HashMap<>();
    private static final java.util.Map<java.util.UUID,
        net.methanium.veiled.network.payload.photography.CameraCapturePayload> WAITING_FOR_FRAME = new java.util.LinkedHashMap<>();

    private ClientPhotographCapture() {}

    public static void captureAtShutter(net.methanium.veiled.network.payload.photography.CameraCapturePayload request) {
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(request.matchId())) return;
        synchronized (WAITING_FOR_FRAME) {
            if (WAITING_FOR_FRAME.size() >= 4) {
                failShutter(request.requestId());
                return;
            }
            WAITING_FOR_FRAME.put(request.requestId(), request);
        }
    }

    // Claimed while a view is extracted, so that view omits guidance and its readback captures exactly this request.
    static net.methanium.veiled.network.payload.photography.CameraCapturePayload claimForExtraction() {
        synchronized (WAITING_FOR_FRAME) {
            if (WAITING_FOR_FRAME.isEmpty()) return null;
            var first = WAITING_FOR_FRAME.entrySet().iterator().next();
            WAITING_FOR_FRAME.remove(first.getKey());
            return first.getValue();
        }
    }

    public static void capture(net.methanium.veiled.network.payload.photography.CameraCapturePayload request) {
        var client = Minecraft.getInstance();
        var work=ClientDiagnostics.beginOperation(request.requestId());
        try {
            net.minecraft.client.Screenshot.takeScreenshot(client.gameRenderer.mainRenderTarget(), image -> {
                var processing=ClientDiagnostics.beginWork(work);
                long copiedPixels = 0;
                WorkOutcome outcome = WorkOutcome.COMPLETED;
                Throwable processingFailure = null;
                try (image) {
                    int width = image.getWidth();
                    int height = image.getHeight();
                    if (width <= 0 || height <= 0) {
                        outcome = WorkOutcome.FAILED;
                        failShutter(request.requestId());
                        return;
                    }
                    var crop = net.methanium.veiled.client.item.CameraProjection.centeredCrop(
                        width, height, WIDTH, HEIGHT);
                    double cropFactor = net.methanium.veiled.client.item.CameraCaptureRenderer
                        .cropFactor(request.focalLengthMm());
                    double cropWidth = crop.width() / cropFactor;
                    double cropHeight = crop.height() / cropFactor;
                    double cropLeft = crop.x() + (crop.width() - cropWidth) / 2.0;
                    double cropTop = crop.y() + (crop.height() - cropHeight) / 2.0;
                    BufferedImage source = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
                    for (int y = 0; y < height; y++) for (int x = 0; x < width; x++) {
                        source.setRGB(x, y, image.getPixel(x, y) & 0x00FFFFFF);
                        copiedPixels++;
                    }
                    BufferedImage resized = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
                    Graphics2D resizeGraphics = resized.createGraphics();
                    resizeGraphics.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                        RenderingHints.VALUE_INTERPOLATION_BICUBIC);
                    resizeGraphics.drawImage(source, 0, 0, WIDTH, HEIGHT,
                        (int) Math.floor(cropLeft), (int) Math.floor(cropTop),
                        (int) Math.ceil(cropLeft + cropWidth), (int) Math.ceil(cropTop + cropHeight), null);
                    resizeGraphics.dispose();
                    int[] pixels = resized.getRGB(0, 0, WIDTH, HEIGHT, null, 0, WIDTH);
                    if (request.flash()) net.methanium.veiled.client.item.CameraFlashEffect.illuminateInPlace(pixels);
                    synchronized (FRAMES) {
                        if (FRAMES.size() >= 4) {
                            var evicted = FRAMES.remove(FRAMES.keySet().iterator().next());
                            completeCapture(evicted.work(), WorkOutcome.CANCELLED, null);
                        }
                        FRAMES.put(request.requestId(), new CapturedFrame(WIDTH, HEIGHT, pixels,work));
                    }
                    Minecraft.getInstance().execute(() -> {
                        if (CameraViewfinderState.isPending(request.requestId())
                                && Minecraft.getInstance().getConnection() != null) net.methanium.veiled.client.network.ClientParticipantRequests.send(
                                    net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family.CAMERA_CAPTURE,
                                    request.matchId(), request.requestId(), request);
                        else captureRejected(request.requestId());
                    });
                    encodeGranted(request.requestId());
                } catch (Exception failure) {
                    outcome = WorkOutcome.of(failure);
                    processingFailure = failure;
                    completeCapture(work,outcome,null);
                    failShutter(request.requestId());
                } finally {
                    ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_PREPARE, processing, copiedPixels, outcome,
                        DiagnosticFailurePoint.PHOTO_READBACK_PROCESS, processingFailure);
                    if (outcome != WorkOutcome.COMPLETED) completeCapture(work, outcome, null);
                }
            });
        } catch (RuntimeException failure) {
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE,work,0,WorkOutcome.of(failure),
                DiagnosticFailurePoint.PHOTO_READBACK_SUBMIT,failure);
            failShutter(request.requestId());
        }
    }

    public static void exposureGranted(CameraExposurePayload payload) {
        synchronized (GRANTS) {
            if (GRANTS.size() >= 4) GRANTS.remove(GRANTS.keySet().iterator().next());
            GRANTS.put(payload.requestId(), payload);
        }
        encodeGranted(payload.requestId());
    }

    public static void captureRejected(java.util.UUID requestId) {
        synchronized (WAITING_FOR_FRAME) { WAITING_FOR_FRAME.remove(requestId); }
        synchronized (FRAMES) {
            var frame = FRAMES.remove(requestId);
            if (frame != null) completeCapture(frame.work(), WorkOutcome.CANCELLED, null);
        }
        synchronized (GRANTS) { GRANTS.remove(requestId); }
    }

    public static void clearPending() {
        synchronized (WAITING_FOR_FRAME) { WAITING_FOR_FRAME.clear(); }
        synchronized (FRAMES) {
            FRAMES.values().forEach(frame -> completeCapture(frame.work(), WorkOutcome.CANCELLED, null));
            FRAMES.clear();
        }
        synchronized (GRANTS) { GRANTS.clear(); }
    }

    private static void encodeGranted(java.util.UUID requestId) {
        CapturedFrame frame;
        CameraExposurePayload grant;
        synchronized (FRAMES) { frame = FRAMES.get(requestId); }
        synchronized (GRANTS) { grant = GRANTS.get(requestId); }
        if (frame == null || grant == null) return;
        synchronized (FRAMES) { FRAMES.remove(requestId); }
        synchronized (GRANTS) { GRANTS.remove(requestId); }
        try {
            ENCODER.execute(() -> encodeAndUpload(grant, frame.pixels(),frame.work()));
        } catch (RuntimeException rejected) {
            completeCapture(frame.work(), WorkOutcome.of(rejected), rejected);
            cancel(grant, "screen.veiled.camera.capture_failed");
        }
    }

    private static void failShutter(java.util.UUID requestId) {
        captureRejected(requestId);
        Minecraft.getInstance().execute(() -> {
            CameraViewfinderState.localCaptureFailed(requestId);
            viewClientMessage("screen.veiled.camera.capture_failed");
        });
    }

    private record CapturedFrame(int width, int height, int[] pixels,ClientDiagnostics.WorkToken work) {}

    private static void encodeAndUpload(CameraExposurePayload payload, int[] pixels,ClientDiagnostics.WorkToken work) {
        var encoding = ClientDiagnostics.beginWork(work);
        WorkOutcome outcome = WorkOutcome.COMPLETED;
        Throwable encodingFailure = null;
        try {
            BufferedImage frame = new BufferedImage(WIDTH, HEIGHT, BufferedImage.TYPE_INT_RGB);
            frame.setRGB(0, 0, WIDTH, HEIGHT, pixels, 0, WIDTH);
            ByteArrayOutputStream bytes = new ByteArrayOutputStream();
            var writers = ImageIO.getImageWritersByFormatName("jpg");
            if (!writers.hasNext()) throw new IOException("JPEG writer unavailable");
            var writer = writers.next();
            try (var output = ImageIO.createImageOutputStream(bytes)) {
                writer.setOutput(output);
                var parameters = writer.getDefaultWriteParam();
                if (parameters.canWriteCompressed()) {
                    parameters.setCompressionMode(javax.imageio.ImageWriteParam.MODE_EXPLICIT);
                    parameters.setCompressionQuality(0.92f);
                }
                writer.write(null, new javax.imageio.IIOImage(frame, null, null), parameters);
            } finally {
                writer.dispose();
            }
            if (bytes.size() > UploadPhotographPayload.MAX_BYTES) {
                outcome = WorkOutcome.FAILED;
                completeCapture(work, outcome, null);
                cancel(payload, "screen.veiled.camera.image_too_large");
                return;
            }
            var upload = new UploadPhotographPayload(payload.matchId(), payload.exposureId(), bytes.toByteArray());
            Minecraft.getInstance().execute(() -> {
                var view = ClientGameState.view();
                if (Minecraft.getInstance().getConnection() != null && view != null
                        && view.matchId().equals(payload.matchId())) {
                    net.methanium.veiled.client.photography.ClientCaptureOperations.submitted(upload,work);
                } else completeCapture(work,WorkOutcome.CANCELLED,null);
            });
        } catch (IOException | RuntimeException failure) {
            outcome = WorkOutcome.of(failure);
            encodingFailure = failure;
            completeCapture(work,outcome,null);
            cancel(payload, "screen.veiled.camera.capture_failed");
        } finally {
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_ENCODE,encoding,1,outcome,DiagnosticFailurePoint.PHOTO_ENCODE,encodingFailure);
        }
    }

    private static void completeCapture(ClientDiagnostics.WorkToken work, WorkOutcome outcome, Throwable failure) {
        ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE,work,1,outcome,DiagnosticFailurePoint.PHOTO_ENCODE,failure);
    }

    private static void cancel(CameraExposurePayload payload, String message) {
        Minecraft.getInstance().execute(() -> {
            var view = ClientGameState.view();
            if (Minecraft.getInstance().getConnection() != null && view != null
                    && view.matchId().equals(payload.matchId())) {
                net.methanium.veiled.client.photography.ClientCaptureOperations.cancel(payload.matchId(), payload.exposureId());
                viewClientMessage(message);
            }
        });
    }

    public static void viewClientMessage(String translationKey) {
        net.methanium.veiled.client.hud.ClientUiState.showInteractionFeedback(
            net.minecraft.network.chat.Component.translatable(translationKey),
            net.methanium.veiled.config.model.VeiledTicks.seconds(3));
    }
}
