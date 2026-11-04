package net.methanium.veiled.network;

import java.io.IOException;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;
import net.methanium.veiled.server.ServerRuntime;

public final class PhotographyNetworking {
    private PhotographyNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(CameraCapturePayload.TYPE, CameraCapturePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CancelCameraExposurePayload.TYPE, CancelCameraExposurePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(UploadPhotographPayload.TYPE, UploadPhotographPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CameraExposurePayload.TYPE, CameraExposurePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OpenCameraPayload.TYPE, OpenCameraPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PhotographResultPayload.TYPE, PhotographResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PhotographViewPayload.TYPE, PhotographViewPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(CancelCameraExposurePayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requireSession(context.server(), payload.matchId(), player.getUUID());
                session.itemOperations().cancelExposure(player.getUUID(), payload.exposureId());
            } catch (RuntimeException failure) {
                reportFailure(player, "cancel_camera_exposure", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(CameraCapturePayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requireSession(context.server(), payload.matchId(), player.getUUID());
                var exposure = session.itemOperations().beginExposure(player.getUUID(), payload.requestId(),
                    payload.cameraId(), payload.focalLengthMm(), payload.flash(), session.phase(),
                    context.server().getTickCount());
                ServerPlayNetworking.send(player, new CameraExposurePayload(session.matchId().value(),
                    exposure.exposureId(), exposure.focalLengthMm()));
            } catch (RuntimeException failure) {
                reportFailure(player, "camera_capture", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(UploadPhotographPayload.TYPE, (payload, context) -> {
            var player = context.player();
            GameSession session = null;
            try {
                session = requireSession(context.server(), payload.matchId(), player.getUUID());
                session.itemOperations().finishExposure(player.getUUID(), payload.exposureId(), payload.jpeg(),
                    context.server().getTickCount());
                ServerPlayNetworking.send(player, new PhotographResultPayload(payload.matchId(), payload.exposureId(), true,
                    "message.veiled.photograph.saved"));
            } catch (IOException | RuntimeException failure) {
                if (session != null) {
                    try {
                         session.itemOperations().cancelExposure(player.getUUID(), payload.exposureId());
                    } catch (RuntimeException notOwnersExposure) {
                        // Do not let an invalid upload cancel another player's capture.
                    }
                }
                ServerPlayNetworking.send(player, new PhotographResultPayload(payload.matchId(), payload.exposureId(), false,
                    "message.veiled.photograph.failed"));
                reportFailure(player, "upload_photograph", failure);
            }
        });
    }

    private static void requireHeld(GameSession session, java.util.UUID itemId, java.util.UUID playerId, ItemKind kind) {
        var item = session.items().require(itemId);
        if (item.kind() != kind || !(item.location() instanceof ItemLocation.Held held)
                || !held.playerId().equals(playerId)) throw new IllegalArgumentException("Required item is not held");
    }

    public static boolean openCamera(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != ItemKind.CAMERA) return false;
        GameSession session = ServerRuntime.get(player.level().getServer()).session();
        if (session == null) return true;
        try {
            var item = new net.methanium.veiled.server.item.ItemStackAdapter()
                .validate(stack, session.matchId().value(), session.items());
            int slot = hand == net.minecraft.world.InteractionHand.MAIN_HAND
                ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
            if (item == null || item.kind() != ItemKind.CAMERA
                    || !item.location().equals(new ItemLocation.Held(player.getUUID(), slot))) return true;
            var lens = session.photography().lensForCamera(item.id());
            ServerPlayNetworking.send(player, new OpenCameraPayload(session.matchId().value(), item.id(),
                lens.minimumMm(), lens.maximumMm()));
        } catch (RuntimeException failure) {
            reportFailure(player, "camera_capture", failure);
        }
        return true;
    }

    public static void openPhotograph(net.minecraft.server.level.ServerPlayer player,
            GameSession session, java.util.UUID itemId) {
        var item = session.items().require(itemId);
        if (item.kind() != ItemKind.PHOTOGRAPH || !session.items().controls(player.getUUID(), itemId)) {
            throw new IllegalArgumentException("Photograph is not controlled by this player");
        }
        try {
            byte[] image = session.photography().readDevelopedPhoto(player.getUUID(), itemId);
            ServerPlayNetworking.send(player, new PhotographViewPayload(session.matchId().value(), itemId, image));
        } catch (IOException failure) {
            throw new java.io.UncheckedIOException(failure);
        }
    }

    public static void developPhotograph(net.minecraft.server.level.ServerPlayer player,
            GameSession session, java.util.UUID itemId) {
        var item = session.items().require(itemId);
        if (item.kind() != ItemKind.CASSETTE || !session.items().controls(player.getUUID(), itemId)) {
            throw new IllegalArgumentException("Cassette is not controlled by this player");
        }
        session.itemOperations().developPhoto(player.getUUID(), item.id(), session.phase());
        session.host().reconcileMatchInventory(session, player.getUUID());
    }

    private static GameSession requireSession(net.minecraft.server.MinecraftServer server,
            java.util.UUID matchId, java.util.UUID playerId) {
        GameSession session = ServerRuntime.get(server).session();
        if (session == null || !session.matchId().value().equals(matchId)
                || !session.requireParticipant(playerId).alive()) throw new IllegalStateException("Match is not active");
        return session;
    }

    private static void reportFailure(net.minecraft.server.level.ServerPlayer player, String action, Throwable failure) {
        VeiledNetworking.sendFailure(player, action,
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", List.of(action)), failure);
    }
}
