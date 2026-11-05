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
import net.minecraft.client.Minecraft;

/** Keeps submitted images alive until the server reports a terminal exposure result. */
public final class ClientCaptureOperations {
    private static final int MAX_OPERATIONS = 4;
    private static final long UPLOAD_RETRY_TICKS = 40;
    private static final long STATUS_RETRY_TICKS = 100;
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
        if (OPERATIONS.size() >= MAX_OPERATIONS && !OPERATIONS.containsKey(payload.exposureId())) {
            if (ClientPlayNetworking.canSend(net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload.TYPE)) {
                ClientPlayNetworking.send(new net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload(
                    payload.matchId(), payload.exposureId()));
            }
            net.methanium.veiled.client.CameraViewfinderState.exposureFailed(payload.exposureId());
            net.methanium.veiled.client.ClientPhotographCapture.viewClientMessage(
                "screen.veiled.camera.capture_failed");
            return;
        }
        Operation operation = OPERATIONS.computeIfAbsent(payload.exposureId(), ignored -> new Operation(payload, tick));
        sendUpload(operation);
    }

    public static Receipt receive(PhotographResultPayload payload) {
        Operation operation = OPERATIONS.get(payload.exposureId());
        if (operation == null || !operation.payload.matchId().equals(payload.matchId())) return Receipt.IGNORED;
        operation.lastStatusTick = tick;
        if (payload.outcome() == PhotographOutcome.UPLOAD_REQUIRED) {
            operation.imageStoredOnServer = false;
            return Receipt.IGNORED;
        }
        if (payload.outcome() == PhotographOutcome.PROCESSING) {
            operation.imageStoredOnServer = true;
            if (operation.processingNotified) return Receipt.IGNORED;
            operation.processingNotified = true;
            return Receipt.PROCESSING_FIRST;
        } else {
            OPERATIONS.remove(payload.exposureId());
            return Receipt.TERMINAL_FIRST;
        }
    }

    public static void clear() { OPERATIONS.clear(); }

    private static void tick(Minecraft client) {
        tick++;
        if (client.getConnection() == null) return;
        for (var iterator = OPERATIONS.values().iterator(); iterator.hasNext();) {
            Operation operation = iterator.next();
            if (!operation.imageStoredOnServer && tick - operation.lastUploadTick >= UPLOAD_RETRY_TICKS) {
                if (++operation.uploadRetries > MAX_RETRIES) {
                    operation.uploadRetries = MAX_RETRIES;
                }
                sendUpload(operation);
            }
            if (tick - operation.lastStatusTick >= STATUS_RETRY_TICKS
                    && ClientPlayNetworking.canSend(PhotographStatusRequestPayload.TYPE)) {
                if (++operation.statusRetries > MAX_RETRIES) {
                    operation.statusRetries = MAX_RETRIES;
                }
                ClientPlayNetworking.send(new PhotographStatusRequestPayload(
                    operation.payload.matchId(), operation.payload.exposureId()));
                operation.lastStatusTick = tick;
            }
        }
    }

    private static void sendUpload(Operation operation) {
        if (!ClientPlayNetworking.canSend(UploadPhotographPayload.TYPE)) return;
        ClientPlayNetworking.send(operation.payload);
        operation.lastUploadTick = tick;
    }

    private static final class Operation {
        private final UploadPhotographPayload payload;
        private long lastUploadTick;
        private long lastStatusTick;
        private boolean processingNotified;
        private boolean imageStoredOnServer;
        private int uploadRetries;
        private int statusRetries;

        private Operation(UploadPhotographPayload payload, long tick) {
            this.payload = payload;
            this.lastUploadTick = tick;
            this.lastStatusTick = tick;
        }
    }

    public enum Receipt { IGNORED, PROCESSING_FIRST, TERMINAL_FIRST }
}
