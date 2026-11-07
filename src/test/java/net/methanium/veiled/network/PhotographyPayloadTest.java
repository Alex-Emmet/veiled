package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;
import io.netty.buffer.Unpooled;
import java.util.UUID;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class PhotographyPayloadTest {
    @Test
    void cameraConfigurationCarriesEquipmentState() {
        var payload = new net.methanium.veiled.network.payload.photography.OpenCameraPayload(
            UUID.randomUUID(), UUID.randomUUID(), 35, 100, 70, true, 0, false, true);
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.photography.OpenCameraPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, net.methanium.veiled.network.payload.photography.OpenCameraPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test
    void popupFeedbackKeepsSessionAndGeneration() {
        var payload = new net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload(
            7, UUID.randomUUID(), 123, "screen.veiled.camera.attachment_rejected");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test
    void captureCancellationKeepsCameraAndRequestIdentity() {
        var payload = new net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test
    void reservationAndRejectionKeepRequestIdentity() {
        UUID match = UUID.randomUUID();
        UUID request = UUID.randomUUID();
        UUID camera = UUID.randomUUID();
        var approved = new net.methanium.veiled.network.payload.photography.CameraExposurePayload(
            match, request, camera, UUID.randomUUID(), 70);
        var rejected = new net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload(
            match, request, camera, "screen.veiled.camera.no_film");
        var approvalBuffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        var rejectionBuffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.photography.CameraExposurePayload.CODEC.encode(approvalBuffer, approved);
            net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload.CODEC.encode(rejectionBuffer, rejected);
            assertEquals(approved, net.methanium.veiled.network.payload.photography.CameraExposurePayload.CODEC.decode(approvalBuffer));
            assertEquals(rejected, net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload.CODEC.decode(rejectionBuffer));
        } finally {
            approvalBuffer.release();
            rejectionBuffer.release();
        }
    }

    @Test
    void photographResultPreservesOutcome() {
        var payload = new net.methanium.veiled.network.payload.photography.PhotographResultPayload(
            UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.network.payload.photography.PhotographOutcome.PROCESSING,
            "message.veiled.photograph.processing");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC.encode(buffer, payload);
            assertEquals(payload,
                net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

    @Test
    void uploadRequiredOutcomeRoundTrips() {
        var payload = new net.methanium.veiled.network.payload.photography.PhotographResultPayload(
            UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.network.payload.photography.PhotographOutcome.UPLOAD_REQUIRED,
            "message.veiled.photograph.upload_required");
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC.encode(buffer, payload);
            assertEquals(payload,
                net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }
}
