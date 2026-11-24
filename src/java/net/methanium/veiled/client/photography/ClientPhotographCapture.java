package net.methanium.veiled.client.photography;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import com.mojang.blaze3d.platform.NativeImage;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;

public final class ClientPhotographCapture {
    private static final ThreadPoolExecutor ENCODER = new ThreadPoolExecutor(1, 1, 0L,
        TimeUnit.MILLISECONDS, new ArrayBlockingQueue<>(2), task -> {
            Thread thread = new Thread(task, "Veiled photograph worker");
            thread.setDaemon(true);
            return thread;
        }, new ThreadPoolExecutor.AbortPolicy());
    private static final java.util.SequencedMap<UUID, CapturedFrame> FRAMES = new LinkedHashMap<>();
    private static final Map<UUID, CameraExposurePayload> GRANTS = new LinkedHashMap<>();
    private static final Map<UUID, CameraCapturePayload> WAITING_FOR_FRAME = new LinkedHashMap<>();
    private static volatile long captureGeneration;

    private ClientPhotographCapture() {}

    public static void captureAtShutter(CameraCapturePayload request) {
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(request.matchId())) return;
        synchronized (WAITING_FOR_FRAME) {
            if (WAITING_FOR_FRAME.size() >= 4) {
                failShutter(request.requestId(), captureGeneration);
                return;
            }
            WAITING_FOR_FRAME.put(request.requestId(), request);
        }
    }

    // Claimed while a view is extracted, so that view omits guidance and its readback captures exactly this request.
    static CameraCapturePayload claimForExtraction() {
        synchronized (WAITING_FOR_FRAME) {
            if (WAITING_FOR_FRAME.isEmpty()) return null;
            var first = WAITING_FOR_FRAME.entrySet().iterator().next();
            WAITING_FOR_FRAME.remove(first.getKey());
            return first.getValue();
        }
    }

    public static void capture(CameraCapturePayload request) {
        var client = Minecraft.getInstance();
        var work = ClientDiagnostics.beginOperation(request.requestId());
        long generation = captureGeneration;
        var target = client.gameRenderer.mainRenderTarget();
        var texture = target.getColorTexture();
        var lease = texture == null ? null : CameraFramePreparer.tryReserve(target.width, target.height, texture.getFormat().blockSize());
        if (lease == null) {
            completeCapture(work, WorkOutcome.FAILED, null);
            failShutter(request.requestId(), generation);
            return;
        }

        try {
            net.minecraft.client.Screenshot.takeScreenshot(target, image -> {
                try {
                    ENCODER.execute(() -> prepareFrame(request, generation, work, lease, image));
                } catch (RuntimeException rejected) {
                    image.close();
                    lease.close();
                    completeCapture(work, WorkOutcome.of(rejected), rejected);
                    failShutter(request.requestId(), generation);
                }
            });
        } catch (RuntimeException failure) {
            lease.close();
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE, work, 0, WorkOutcome.of(failure),
                DiagnosticFailurePoint.PHOTO_READBACK_SUBMIT, failure);
            failShutter(request.requestId(), generation);
        }
    }

    private static void prepareFrame(CameraCapturePayload request, long generation, ClientDiagnostics.WorkToken work,
            CameraFramePreparer.Lease lease, NativeImage image) {
        var processing = ClientDiagnostics.beginWork(work);
        long pixels = (long) image.getWidth() * image.getHeight();
        WorkOutcome outcome = WorkOutcome.COMPLETED;
        RuntimeException failure = null;
        try (lease; image) {
            if (captureGeneration != generation) {
                outcome = WorkOutcome.CANCELLED;
                return;
            }

            var prepared = CameraFramePreparer.prepare(image, request.focalLengthMm(), request.flash());
            Minecraft.getInstance().execute(() -> adoptFrame(request, new CapturedFrame(prepared, work, generation)));
        } catch (RuntimeException rejected) {
            outcome = WorkOutcome.of(rejected);
            failure = rejected;
            failShutter(request.requestId(), generation);
        } finally {
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_PREPARE, processing, pixels, outcome,
                DiagnosticFailurePoint.PHOTO_READBACK_PROCESS, failure);
            if (outcome != WorkOutcome.COMPLETED) completeCapture(work, outcome, failure);
        }
    }

    private static void adoptFrame(CameraCapturePayload request, CapturedFrame frame) {
        var view = ClientGameState.view();
        if (frame.generation() != captureGeneration || !CameraViewfinderState.isPending(request.requestId())
                || Minecraft.getInstance().getConnection() == null || view == null || !view.matchId().equals(request.matchId())) {
            completeCapture(frame.work(), WorkOutcome.CANCELLED, null);
            return;
        }

        if (FRAMES.size() >= 4) completeCapture(FRAMES.pollFirstEntry().getValue().work(), WorkOutcome.CANCELLED, null);
        FRAMES.put(request.requestId(), frame);
        net.methanium.veiled.client.network.ClientParticipantRequests.send(
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family.CAMERA_CAPTURE,
            request.matchId(), request.requestId(), request);
        encodeGranted(request.requestId());
    }

    public static void exposureGranted(CameraExposurePayload payload) {
        if (!CameraViewfinderState.isPending(payload.requestId()) && !FRAMES.containsKey(payload.requestId())) return;
        if (GRANTS.size() >= 4) GRANTS.remove(GRANTS.keySet().iterator().next());
        GRANTS.put(payload.requestId(), payload);
        encodeGranted(payload.requestId());
    }

    public static void captureRejected(UUID requestId) {
        synchronized (WAITING_FOR_FRAME) { WAITING_FOR_FRAME.remove(requestId); }
        var frame = FRAMES.remove(requestId);
        if (frame != null) completeCapture(frame.work(), WorkOutcome.CANCELLED, null);
        GRANTS.remove(requestId);
    }

    public static void clearPending() {
        captureGeneration++;
        synchronized (WAITING_FOR_FRAME) { WAITING_FOR_FRAME.clear(); }
        FRAMES.values().forEach(frame -> completeCapture(frame.work(), WorkOutcome.CANCELLED, null));
        FRAMES.clear();
        GRANTS.clear();
    }

    private static void encodeGranted(UUID requestId) {
        var frame = FRAMES.get(requestId);
        var grant = GRANTS.get(requestId);
        if (frame == null || grant == null) return;

        FRAMES.remove(requestId);
        GRANTS.remove(requestId);
        try {
            ENCODER.execute(() -> encodeAndUpload(grant, frame));
        } catch (RuntimeException rejected) {
            completeCapture(frame.work(), WorkOutcome.of(rejected), rejected);
            cancel(grant, frame.generation(), "screen.veiled.camera.capture_failed");
        }
    }

    private static void failShutter(UUID requestId, long generation) {
        Minecraft.getInstance().execute(() -> {
            if (captureGeneration != generation || !CameraViewfinderState.isPending(requestId)) return;
            captureRejected(requestId);
            CameraViewfinderState.localCaptureFailed(requestId);
            viewClientMessage("screen.veiled.camera.capture_failed");
        });
    }

    private record CapturedFrame(int[] pixels, ClientDiagnostics.WorkToken work, long generation) {}

    private static void encodeAndUpload(CameraExposurePayload payload, CapturedFrame captured) {
        var work = captured.work();
        if (captureGeneration != captured.generation()) {
            completeCapture(work, WorkOutcome.CANCELLED, null);
            return;
        }

        var encoding = ClientDiagnostics.beginWork(work);
        WorkOutcome outcome = WorkOutcome.COMPLETED;
        Throwable encodingFailure = null;
        try {
            int width = CameraFramePreparer.WIDTH;
            int height = CameraFramePreparer.HEIGHT;
            BufferedImage frame = new BufferedImage(width, height, BufferedImage.TYPE_INT_RGB);
            frame.setRGB(0, 0, width, height, captured.pixels(), 0, width);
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
                cancel(payload, captured.generation(), "screen.veiled.camera.image_too_large");
                return;
            }
            var upload = new UploadPhotographPayload(payload.matchId(), payload.exposureId(), bytes.toByteArray());
            Minecraft.getInstance().execute(() -> {
                var view = ClientGameState.view();
                if (captureGeneration == captured.generation() && Minecraft.getInstance().getConnection() != null
                        && view != null && view.matchId().equals(payload.matchId())) {
                    net.methanium.veiled.client.photography.ClientCaptureOperations.submitted(upload,work);
                } else completeCapture(work,WorkOutcome.CANCELLED,null);
            });
        } catch (IOException | RuntimeException failure) {
            outcome = WorkOutcome.of(failure);
            encodingFailure = failure;
            completeCapture(work,outcome,null);
            cancel(payload, captured.generation(), "screen.veiled.camera.capture_failed");
        } finally {
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_ENCODE,encoding,1,outcome,DiagnosticFailurePoint.PHOTO_ENCODE,encodingFailure);
        }
    }

    private static void completeCapture(ClientDiagnostics.WorkToken work, WorkOutcome outcome, Throwable failure) {
        ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE,work,1,outcome,DiagnosticFailurePoint.PHOTO_ENCODE,failure);
    }

    private static void cancel(CameraExposurePayload payload, long generation, String message) {
        Minecraft.getInstance().execute(() -> {
            var view = ClientGameState.view();
            if (captureGeneration == generation && Minecraft.getInstance().getConnection() != null
                    && view != null && view.matchId().equals(payload.matchId())) {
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
