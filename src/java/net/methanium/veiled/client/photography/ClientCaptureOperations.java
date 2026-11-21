package net.methanium.veiled.client.photography;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.photography.PhotographOutcome;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.minecraft.client.Minecraft;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;

/** Keeps submitted images alive until the server reports a terminal exposure result. */
public final class ClientCaptureOperations {
    private static final int MAX_OPERATIONS = 4;
    private static final long UPLOAD_RETRY_TICKS = 40;
    private static final long STATUS_RETRY_TICKS = 100;
    private static final long MAX_STATUS_RETRY_TICKS = 1200;
    private static final int MAX_RETRIES = 20;
    private static final Map<UUID, Operation> OPERATIONS = new HashMap<>();
    private static long tick;
    private static boolean registered;

    private ClientCaptureOperations() {}

    public static void register() {
        if (registered) return;
        registered = true;
        ClientTickEvents.END_CLIENT_TICK.register(client -> tick(client));
    }

    public static void submitted(UploadPhotographPayload payload) {
        submitted(payload,null);
    }

    public static void submitted(UploadPhotographPayload payload, ClientDiagnostics.WorkToken work) {
        if (OPERATIONS.values().stream().filter(operation -> operation.payload != null).count() >= MAX_OPERATIONS
                && !OPERATIONS.containsKey(payload.exposureId())) {
            cancel(payload.matchId(), payload.exposureId());
            complete(work,WorkOutcome.FAILED);
            net.methanium.veiled.client.photography.ClientPhotographCapture.viewClientMessage(
                "screen.veiled.camera.capture_failed");
            return;
        }
        Operation operation = OPERATIONS.computeIfAbsent(payload.exposureId(),
            ignored -> new Operation(payload.matchId(), payload.exposureId(), payload));
        if(operation.work==null)operation.work=work;
        sendUpload(operation);
    }

    public static void cancel(UUID matchId, UUID exposureId) {
        Operation operation = OPERATIONS.computeIfAbsent(exposureId, ignored -> new Operation(matchId, exposureId, null));
        operation.cancelRequested = true;
        sendCancellation(operation);
    }

    public static void deferred(net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload reply) {
        var operation = OPERATIONS.get(reply.operationId());
        if (operation == null
                || !(reply.context() instanceof net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Context.Match match)
                || !operation.matchId.equals(match.id())) return;
        long deadline = tick + reply.retryAfterTicks();
        switch (reply.family()) {
            case PHOTO_UPLOAD -> operation.uploadRetryAt = deadline;
            case PHOTO_STATUS, EXPOSURE_CANCEL -> operation.statusRetryAt = deadline;
            default -> { }
        }
    }

    public static boolean retry(UUID matchId, UUID exposureId) {
        var operation = OPERATIONS.get(exposureId);
        if (operation == null || !operation.matchId.equals(matchId) || !operation.unresolved) return false;
        operation.unresolved = false;
        operation.statusRetries = 0;
        operation.statusRetryAt = tick;
        if (!operation.imageStoredOnServer) {
            operation.uploadRetries = 0;
            operation.uploadRetryAt = tick;
        }
        return true;
    }

    private static void unresolved(Operation operation) {
        if (operation.unresolved) return;
        operation.unresolved = true;
        ClientPhotographCapture.viewClientMessage("screen.veiled.camera.outcome_unknown");
    }

    public static Receipt receive(PhotographResultPayload payload) {
        Operation operation = OPERATIONS.get(payload.exposureId());
        if (operation == null || !operation.matchId.equals(payload.matchId())) return Receipt.IGNORED;
        operation.statusRetryAt = tick + STATUS_RETRY_TICKS;
        operation.statusRetries = 0;
        if (payload.outcome() == PhotographOutcome.UPLOAD_REQUIRED) {
            operation.imageStoredOnServer = false;
            if (!operation.cancelRequested && operation.uploadRetries >= MAX_RETRIES) unresolved(operation);
            return Receipt.IGNORED;
        }
        if (payload.outcome() == PhotographOutcome.PROCESSING) {
            operation.imageStoredOnServer = true;
            operation.unresolved = false;
            if (operation.processingNotified) return Receipt.IGNORED;
            operation.processingNotified = true;
            return Receipt.PROCESSING_FIRST;
        } else {
            complete(operation.work,payload.outcome()==PhotographOutcome.SAVED?WorkOutcome.COMPLETED
                :operation.cancelRequested?WorkOutcome.CANCELLED:WorkOutcome.FAILED);
            OPERATIONS.remove(payload.exposureId());
            return Receipt.TERMINAL_FIRST;
        }
    }

    public static void clear() {
        OPERATIONS.values().forEach(operation -> complete(operation.work,WorkOutcome.CANCELLED));
        OPERATIONS.clear();
    }

    private static void complete(ClientDiagnostics.WorkToken work,WorkOutcome outcome) {
        ClientDiagnostics.completeWork(DiagnosticStage.PHOTO_CAPTURE,work,1,outcome,DiagnosticFailurePoint.PHOTO_UPLOAD,null);
    }

    private static void tick(Minecraft client) {
        tick++;
        if (client.getConnection() == null) return;
        for (Operation operation : OPERATIONS.values()) {
            if (operation.unresolved) continue;
            if (operation.statusRetries >= MAX_RETRIES && tick >= operation.statusRetryAt) {
                unresolved(operation);
                continue;
            }
            if (!operation.cancelRequested && !operation.imageStoredOnServer
                    && operation.uploadRetries < MAX_RETRIES
                    && tick >= operation.uploadRetryAt) {
                sendUpload(operation);
            }
            long statusInterval = Math.min(MAX_STATUS_RETRY_TICKS,
                STATUS_RETRY_TICKS << Math.min(operation.statusRetries, 4));
            if (operation.statusRetries < MAX_RETRIES && tick >= operation.statusRetryAt
                    && ClientPlayNetworking.canSend(PhotographStatusRequestPayload.TYPE)) {
                if (operation.cancelRequested && !operation.imageStoredOnServer) {
                    sendCancellation(operation);
                } else {
                    ClientPlayNetworking.send(new PhotographStatusRequestPayload(operation.matchId, operation.exposureId));
                }
                operation.statusRetries++;
                operation.statusRetryAt = tick + statusInterval;
            }
        }
    }

    private static void sendUpload(Operation operation) {
        if (operation.payload == null || operation.cancelRequested || operation.imageStoredOnServer
                || operation.uploadRetries >= MAX_RETRIES || !ClientPlayNetworking.canSend(UploadPhotographPayload.TYPE)) return;
        ClientPlayNetworking.send(operation.payload);
        operation.uploadRetries++;
        operation.uploadRetryAt = tick + UPLOAD_RETRY_TICKS;
    }

    private static void sendCancellation(Operation operation) {
        if (!ClientPlayNetworking.canSend(CancelCameraExposurePayload.TYPE)) return;
        ClientPlayNetworking.send(new CancelCameraExposurePayload(operation.matchId, operation.exposureId));
        operation.statusRetryAt = tick + STATUS_RETRY_TICKS;
    }

    private static final class Operation {
        private final UUID matchId;
        private final UUID exposureId;
        private final UploadPhotographPayload payload;
        private long uploadRetryAt;
        private long statusRetryAt;
        private boolean processingNotified;
        private boolean imageStoredOnServer;
        private int uploadRetries;
        private int statusRetries;
        private boolean cancelRequested;
        private boolean unresolved;
        private ClientDiagnostics.WorkToken work;

        private Operation(UUID matchId, UUID exposureId, UploadPhotographPayload payload) {
            this.matchId = matchId;
            this.exposureId = exposureId;
            this.payload = payload;
            this.uploadRetryAt = tick + UPLOAD_RETRY_TICKS;
            this.statusRetryAt = tick + STATUS_RETRY_TICKS;
        }
    }

    public enum Receipt { IGNORED, PROCESSING_FIRST, TERMINAL_FIRST }
}
