package net.methanium.veiled.network;

import static net.methanium.veiled.network.PayloadCodecAssertions.assertRoundTrip;
import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.UUID;
import org.junit.jupiter.api.Test;

class PhotographyPayloadTest {
    @Test
    void cameraConfigurationCarriesEquipmentState() {
        var payload = new net.methanium.veiled.network.payload.photography.OpenCameraPayload(
            UUID.randomUUID(), UUID.randomUUID(), 35, 100, 70, true, 0, false, true);
        assertRoundTrip(net.methanium.veiled.network.payload.photography.OpenCameraPayload.CODEC, payload);
    }

    @Test
    void popupFeedbackKeepsSessionAndGeneration() {
        var payload = new net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload(
            7, UUID.randomUUID(), 123, "screen.veiled.camera.attachment_rejected");
        assertRoundTrip(net.methanium.veiled.network.payload.inventory.ItemPopupFeedbackPayload.CODEC, payload);
    }

    @Test
    void captureCancellationKeepsCameraAndRequestIdentity() {
        var payload = new net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload(
            UUID.randomUUID(), UUID.randomUUID(), UUID.randomUUID());
        assertRoundTrip(net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload.CODEC, payload);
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
        assertRoundTrip(net.methanium.veiled.network.payload.photography.CameraExposurePayload.CODEC, approved);
        assertRoundTrip(net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload.CODEC, rejected);
    }

    @Test
    void photographResultPreservesOutcome() {
        var payload = new net.methanium.veiled.network.payload.photography.PhotographResultPayload(
            UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.network.payload.photography.PhotographOutcome.PROCESSING,
            "message.veiled.photograph.processing");
        assertRoundTrip(net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC, payload);
    }

    @Test
    void uploadRequiredOutcomeRoundTrips() {
        var payload = new net.methanium.veiled.network.payload.photography.PhotographResultPayload(
            UUID.randomUUID(), UUID.randomUUID(),
            net.methanium.veiled.network.payload.photography.PhotographOutcome.UPLOAD_REQUIRED,
            "message.veiled.photograph.upload_required");
        assertRoundTrip(net.methanium.veiled.network.payload.photography.PhotographResultPayload.CODEC, payload);
    }
}
