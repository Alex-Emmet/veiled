package net.methanium.veiled.client.photography;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.Semaphore;
import java.util.concurrent.ThreadPoolExecutor;
import java.util.concurrent.TimeUnit;
import javax.imageio.ImageIO;
import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientSpatialState;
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
    private static final Semaphore ENCODED_COMPLETIONS = new Semaphore(3);
    private static final java.util.SequencedMap<UUID, CapturedFrame> FRAMES = new LinkedHashMap<>();
    private static final Map<UUID, CameraExposurePayload> GRANTS = new LinkedHashMap<>();
    private static final java.util.SequencedMap<UUID, Shutter> WAITING_FOR_FRAME = new LinkedHashMap<>();
    private static volatile long captureGeneration;

    private ClientPhotographCapture() {}

    record FrameOwner(long generation, ClientPacketListener connection, long connectionEpoch, long spatialSequence) {
        boolean current(Minecraft client) {
            return captureGeneration == generation && connection != null && client.getConnection() == connection
                && ClientSpatialState.connectionEpoch() == connectionEpoch && ClientSpatialState.sequence() == spatialSequence;
        }
    }

    public record Shutter(CameraCapturePayload request, FrameOwner owner) {}

    public static void captureAtShutter(CameraCapturePayload request) {
        var view = ClientGameState.view();
        if (view == null || !view.matchId().equals(request.matchId())) return;
        queueShutter(request);
    }

    private static void queueShutter(CameraCapturePayload request) {
        synchronized (WAITING_FOR_FRAME) {
            if (WAITING_FOR_FRAME.size() >= 4) {
                failShutter(request.requestId(), captureGeneration);
                return;
            }
            var owner = new FrameOwner(captureGeneration, Minecraft.getInstance().getConnection(),
                ClientSpatialState.connectionEpoch(), ClientSpatialState.sequence());
            WAITING_FOR_FRAME.put(request.requestId(), new Shutter(request, owner));
        }
    }

    // Claimed while a view is extracted, so that view omits guidance and its readback captures exactly this request.
    static Shutter claimForExtraction() {
        synchronized (WAITING_FOR_FRAME) {
            var first = WAITING_FOR_FRAME.pollFirstEntry();
            return first == null ? null : first.getValue();
        }
    }

    public static void capture(CapturePurpose purpose) {
        RenderSystem.assertOnRenderThread();
        var client = Minecraft.getInstance();
        var request = purpose.photograph();
        var owner = purpose.shutter().owner();
        if (!owner.current(client)) {
            failShutter(request.requestId(), owner.generation());
            return;
        }

        var work = ClientDiagnostics.beginOperation(request.requestId());
        var target = client.gameRenderer.mainRenderTarget();
        var texture = target.getColorTexture();
        var lease = texture == null ? null : CameraFramePreparer.tryReserve(target.width, target.height, texture.getFormat().blockSize());
        if (lease == null) {
            completeCapture(work, WorkOutcome.FAILED, null);
            failShutter(request.requestId(), owner.generation());
            return;
        }

        try {
            net.minecraft.client.Screenshot.takeScreenshot(target, image -> {
                try {
                    RenderSystem.assertOnRenderThread();
                    if (!owner.current(client)) {
                        image.close();
                        lease.close();
                        completeCapture(work, WorkOutcome.CANCELLED, null);
                        failShutter(request.requestId(), owner.generation());
                        return;
                    }
                    ENCODER.execute(() -> prepareFrame(request, owner, work, lease, image));
                } catch (RuntimeException rejected) {
                    image.close();
                    lease.close();
                    completeCapture(work, WorkOutcome.of(rejected), rejected);
                    failShutter(request.requestId(), owner.generation());
                }
            });
        } catch (RuntimeException failure) {
            lease.close();
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE, work, 0, WorkOutcome.of(failure),
                DiagnosticFailurePoint.PHOTO_READBACK_SUBMIT, failure);
            failShutter(request.requestId(), owner.generation());
        }
    }

    private static void prepareFrame(CameraCapturePayload request, FrameOwner owner, ClientDiagnostics.WorkToken work,
            CameraFramePreparer.Lease lease, NativeImage image) {
        ClientDiagnostics.WorkToken processing = null;
        long pixels = (long) image.getWidth() * image.getHeight();
        WorkOutcome outcome = WorkOutcome.COMPLETED;
        RuntimeException failure = null;
        try (lease; image) {
            processing = ClientDiagnostics.beginWork(work);
            if (captureGeneration != owner.generation()) {
                outcome = WorkOutcome.CANCELLED;
                return;
            }

            var output = CameraFramePreparer.tryReserveOutput();
            if (output == null) throw new IllegalStateException("Photograph processing memory is busy");
            try {
                var prepared = CameraFramePreparer.prepare(image, request.focalLengthMm(), request.flash());
                Minecraft.getInstance().execute(() -> adoptFrame(new CapturedFrame(request, prepared, work, owner, output)));
            } catch (RuntimeException | Error rejected) {
                output.close();
                throw rejected;
            }
        } catch (RuntimeException rejected) {
            outcome = WorkOutcome.of(rejected);
            failure = rejected;
            failShutter(request.requestId(), owner.generation());
        } finally {
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_PREPARE, processing, pixels, outcome,
                DiagnosticFailurePoint.PHOTO_READBACK_PROCESS, failure);
            if (outcome != WorkOutcome.COMPLETED) completeCapture(work, outcome, failure);
        }
    }

    private static void adoptFrame(CapturedFrame frame) {
        var request = frame.request();
        var view = ClientGameState.view();
        if (!frame.owner().current(Minecraft.getInstance()) || !CameraViewfinderState.isPending(request.requestId())
                || view == null || !view.matchId().equals(request.matchId())) {
            discard(frame);
            failShutter(request.requestId(), frame.owner().generation());
            return;
        }

        if (FRAMES.size() >= 4 && !FRAMES.containsKey(request.requestId())) discard(FRAMES.pollFirstEntry().getValue());
        var replaced = FRAMES.put(request.requestId(), frame);
        if (replaced != null) discard(replaced);
        var submission = net.methanium.veiled.client.network.ClientParticipantRequests.send(
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family.CAMERA_CAPTURE,
            request.matchId(), request.requestId(), request);
        if (submission.submitted()) encodeGranted(request.requestId());
        else failShutter(request.requestId(), frame.owner().generation());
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
        if (frame != null) discard(frame);
        GRANTS.remove(requestId);
    }

    public static void clearPending() {
        captureGeneration++;
        synchronized (WAITING_FOR_FRAME) { WAITING_FOR_FRAME.clear(); }
        FRAMES.values().forEach(ClientPhotographCapture::discard);
        FRAMES.clear();
        GRANTS.clear();
    }

    private static void encodeGranted(UUID requestId) {
        var frame = FRAMES.get(requestId);
        var grant = GRANTS.get(requestId);
        if (frame == null || grant == null) return;
        if (!grant.matchId().equals(frame.request().matchId()) || !grant.cameraId().equals(frame.request().cameraId())) {
            GRANTS.remove(requestId);
            return;
        }

        FRAMES.remove(requestId);
        GRANTS.remove(requestId);
        if (!frame.owner().current(Minecraft.getInstance())) {
            discard(frame);
            cancel(grant, frame.owner(), "screen.veiled.camera.capture_failed");
            return;
        }

        try {
            ENCODER.execute(() -> encodeAndUpload(grant, frame));
        } catch (RuntimeException rejected) {
            frame.pixelsLease().close();
            completeCapture(frame.work(), WorkOutcome.of(rejected), rejected);
            cancel(grant, frame.owner(), "screen.veiled.camera.capture_failed");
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

    private record CapturedFrame(CameraCapturePayload request, int[] pixels, ClientDiagnostics.WorkToken work, FrameOwner owner,
            CameraFramePreparer.Lease pixelsLease) {}

    private static void discard(CapturedFrame frame) {
        frame.pixelsLease().close();
        completeCapture(frame.work(), WorkOutcome.CANCELLED, null);
    }

    private static void encodeAndUpload(CameraExposurePayload payload, CapturedFrame captured) {
        var work = captured.work();
        var owner = captured.owner();
        if (captureGeneration != owner.generation()) {
            discard(captured);
            return;
        }

        if (!ENCODED_COMPLETIONS.tryAcquire()) {
            captured.pixelsLease().close();
            completeCapture(work, WorkOutcome.FAILED, null);
            cancel(payload, owner, "screen.veiled.camera.capture_failed");
            return;
        }

        ClientDiagnostics.WorkToken encoding = null;
        WorkOutcome outcome = WorkOutcome.COMPLETED;
        Throwable encodingFailure = null;
        boolean delivered = false;
        try (var pixels = captured.pixelsLease()) {
            encoding = ClientDiagnostics.beginWork(work);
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
                cancel(payload, owner, "screen.veiled.camera.image_too_large");
                return;
            }
            var upload = new UploadPhotographPayload(payload.matchId(), payload.exposureId(), bytes.toByteArray());
            Minecraft.getInstance().execute(() -> {
                try {
                    var view = ClientGameState.view();
                    if (owner.current(Minecraft.getInstance()) && view != null && view.matchId().equals(payload.matchId())) {
                        ClientCaptureOperations.submitted(upload, work);
                    } else {
                        completeCapture(work, WorkOutcome.CANCELLED, null);
                        cancel(payload, owner, "screen.veiled.camera.capture_failed");
                    }
                } finally {
                    ENCODED_COMPLETIONS.release();
                }
            });
            delivered = true;
        } catch (IOException | RuntimeException failure) {
            outcome = WorkOutcome.of(failure);
            encodingFailure = failure;
            completeCapture(work, outcome, null);
            cancel(payload, owner, "screen.veiled.camera.capture_failed");
        } finally {
            if (!delivered) ENCODED_COMPLETIONS.release();
            ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_ENCODE, encoding, 1, outcome,
                DiagnosticFailurePoint.PHOTO_ENCODE, encodingFailure);
        }
    }

    private static void completeCapture(ClientDiagnostics.WorkToken work, WorkOutcome outcome, Throwable failure) {
        ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE, work, 1, outcome, DiagnosticFailurePoint.PHOTO_ENCODE, failure);
    }

    private static void cancel(CameraExposurePayload payload, FrameOwner owner, String message) {
        Minecraft.getInstance().execute(() -> {
            var client = Minecraft.getInstance();
            var view = ClientGameState.view();
            if (captureGeneration == owner.generation() && client.getConnection() == owner.connection()
                    && ClientSpatialState.connectionEpoch() == owner.connectionEpoch()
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
