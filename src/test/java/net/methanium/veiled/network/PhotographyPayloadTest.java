package net.methanium.veiled.network;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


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
    private static <T> void assertRoundTrip(net.minecraft.network.codec.StreamCodec<RegistryFriendlyByteBuf, T> codec, T payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            codec.encode(buffer, payload);
            assertEquals(payload, codec.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }

}
