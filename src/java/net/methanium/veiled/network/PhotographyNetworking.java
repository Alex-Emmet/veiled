package net.methanium.veiled.network;

import java.io.IOException;
import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemLocation;
import net.methanium.veiled.game.photography.CameraRejectedException;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographOutcome;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.methanium.veiled.network.payload.photography.UploadPhotographPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.network.photography.PhotographOpenFailure;

public final class PhotographyNetworking {
    private PhotographyNetworking() {}

    public static void registerTypes() {
        PayloadTypeRegistry.serverboundPlay().register(CameraCapturePayload.TYPE, CameraCapturePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CancelCameraExposurePayload.TYPE, CancelCameraExposurePayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(CancelCameraCaptureRequestPayload.TYPE,
            CancelCameraCaptureRequestPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(UploadPhotographPayload.TYPE, UploadPhotographPayload.CODEC);
        PayloadTypeRegistry.serverboundPlay().register(
            net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload.TYPE,
            net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CameraExposurePayload.TYPE, CameraExposurePayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(OpenCameraPayload.TYPE, OpenCameraPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PhotographResultPayload.TYPE, PhotographResultPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(CameraCaptureRejectedPayload.TYPE, CameraCaptureRejectedPayload.CODEC);
        PayloadTypeRegistry.clientboundPlay().register(PhotographViewPayload.TYPE, PhotographViewPayload.CODEC);
    }

    public static void registerServer() {
        ServerPlayNetworking.registerGlobalReceiver(
            net.methanium.veiled.network.payload.photography.PhotographStatusRequestPayload.TYPE, (payload, context) -> {
                var player = context.player();
                try {
                    GameSession session = requireSession(context.server(), payload.matchId(), player.getUUID());
                    reconcileExposure(player, session, payload.exposureId(), false);
                } catch (RuntimeException failure) {
                    // A failed status lookup is not evidence that an exposure failed.
                    reportFailure(player, "upload_photograph", failure);
                }
            });
        ServerPlayNetworking.registerGlobalReceiver(CancelCameraExposurePayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requireSession(context.server(), payload.matchId(), player.getUUID());
                reconcileExposure(player, session, payload.exposureId(), true);
            } catch (RuntimeException failure) {
                reportFailure(player, "cancel_camera_exposure", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(CancelCameraCaptureRequestPayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requireSession(context.server(), payload.matchId(), player.getUUID());
                var exposure = session.itemOperations().cancelExposureRequest(player.getUUID(), payload.requestId());
                if (exposure == null || session.photography().exposure(exposure.exposureId()).status()
                        == net.methanium.veiled.game.photography.ExposureStatus.CANCELLED) {
                    ServerPlayNetworking.send(player, new CameraCaptureRejectedPayload(payload.matchId(),
                        payload.requestId(), payload.cameraId(), "screen.veiled.camera.capture_failed"));
                } else {
                    ServerPlayNetworking.send(player, new CameraExposurePayload(payload.matchId(), payload.requestId(),
                        exposure.cameraId(), exposure.exposureId(), exposure.focalLengthMm()));
                    reconcileExposure(player, session, exposure.exposureId(), false);
                }
            } catch (RuntimeException failure) {
                reportFailure(player, "cancel_camera_capture", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(CameraCapturePayload.TYPE, (payload, context) -> {
            var player = context.player();
            try {
                GameSession session = requirePhysicalSession(player, payload.matchId());
                requireEquippedCamera(player, session, payload.cameraId());
                requireAimingCamera(player, payload.cameraId());
                var exposure = session.itemOperations().beginExposure(player.getUUID(), payload.requestId(),
                    payload.cameraId(), payload.focalLengthMm(), payload.flash(), session.phase(),
                    context.server().getTickCount());
                var target = player.pick(128.0, 1.0F, false);
                java.util.UUID targetEntityId = target instanceof net.minecraft.world.phys.EntityHitResult entityHit
                    ? entityHit.getEntity().getUUID() : null;
                session.itemOperations().recordCaptureMetadata(exposure.exposureId(),
                    player.level().dimension().identifier().toString(), player.getX(), player.getY(), player.getZ(),
                    player.getYRot(), player.getXRot(), session.phase().name(), targetEntityId);
                ServerPlayNetworking.send(player, new CameraExposurePayload(session.matchId().value(),
                    payload.requestId(), payload.cameraId(), exposure.exposureId(), exposure.focalLengthMm()));
            } catch (CameraRejectedException rejected) {
                ServerPlayNetworking.send(player, new CameraCaptureRejectedPayload(payload.matchId(), payload.requestId(),
                    payload.cameraId(), captureFailureMessage(rejected)));
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Camera capture failed: player={}, camera={}, request={}",
                    player.getUUID(), payload.cameraId(), payload.requestId(), failure);
                ServerPlayNetworking.send(player, new CameraCaptureRejectedPayload(payload.matchId(), payload.requestId(),
                    payload.cameraId(), "screen.veiled.camera.capture_failed"));
                reportFailure(player, "camera_capture", failure);
            }
        });
        ServerPlayNetworking.registerGlobalReceiver(UploadPhotographPayload.TYPE, (payload, context) -> {
            var player = context.player();
            GameSession session = null;
            PhotographOutcome outcome;
            String message;
            try {
                session = requireSession(context.server(), payload.matchId(), player.getUUID());
                session.itemOperations().finishExposure(player.getUUID(), payload.exposureId(), payload.jpeg(),
                    context.server().getTickCount());
                outcome = PhotographOutcome.SAVED;
                message = "message.veiled.photograph.saved";
            } catch (IOException | RuntimeException failure) {
                net.methanium.veiled.game.photography.ExposureStatus status = null;
                if (session != null) {
                    try {
                        status = session.photography().exposure(payload.exposureId()).status();
                    } catch (RuntimeException unknownExposure) {
                        // The upload may refer to an expired or unknown reservation.
                    }
                }
                if (session == null) {
                    outcome = PhotographOutcome.REJECTED;
                    message = "message.veiled.photograph.failed";
                } else if (status == net.methanium.veiled.game.photography.ExposureStatus.COMMITTED) {
                    outcome = PhotographOutcome.SAVED;
                    message = "message.veiled.photograph.saved";
                } else if (status == net.methanium.veiled.game.photography.ExposureStatus.IMAGE_STORED) {
                    outcome = PhotographOutcome.PROCESSING;
                    message = "message.veiled.photograph.processing";
                } else if (status == net.methanium.veiled.game.photography.ExposureStatus.RESERVED
                        && failure instanceof IOException) {
                    outcome = PhotographOutcome.UPLOAD_REQUIRED;
                    message = "message.veiled.photograph.upload_required";
                } else {
                    outcome = PhotographOutcome.REJECTED;
                    message = "message.veiled.photograph.failed";
                    if (session != null && status == net.methanium.veiled.game.photography.ExposureStatus.RESERVED) {
                        try {
                            session.itemOperations().cancelExposure(player.getUUID(), payload.exposureId());
                        } catch (RuntimeException ignored) {
                            // Cancellation is limited to the owner's active reservation.
                        }
                    }
                }
                net.methanium.veiled.Veiled.LOGGER.error(
                    "Photograph upload failed: match={}, player={}, exposure={}, status={}",
                    payload.matchId(), player.getUUID(), payload.exposureId(), status, failure);
            }
            ServerPlayNetworking.send(player, new PhotographResultPayload(payload.matchId(), payload.exposureId(), outcome, message));
        });
    }

    private static void reconcileExposure(net.minecraft.server.level.ServerPlayer player,
            GameSession session, java.util.UUID exposureId, boolean cancel) {
        net.methanium.veiled.game.photography.ExposureRecord exposure;
        try {
            exposure = session.photography().exposure(exposureId);
        } catch (IllegalArgumentException unknownExposure) {
            ServerPlayNetworking.send(player, new PhotographResultPayload(session.matchId().value(), exposureId,
                PhotographOutcome.REJECTED, "message.veiled.photograph.failed"));
            return;
        }
        if (!exposure.photographer().equals(player.getUUID())) {
            throw new IllegalArgumentException("Exposure belongs to another player");
        }
        if (cancel && exposure.status() == net.methanium.veiled.game.photography.ExposureStatus.RESERVED) {
            session.itemOperations().cancelExposure(player.getUUID(), exposureId);
            exposure = session.photography().exposure(exposureId);
        }
        PhotographOutcome outcome = switch (exposure.status()) {
            case COMMITTED -> PhotographOutcome.SAVED;
            case RESERVED -> PhotographOutcome.UPLOAD_REQUIRED;
            case IMAGE_STORED -> PhotographOutcome.PROCESSING;
            case CANCELLED -> PhotographOutcome.REJECTED;
        };
        String message = switch (outcome) {
            case UPLOAD_REQUIRED -> "message.veiled.photograph.upload_required";
            case SAVED -> "message.veiled.photograph.saved";
            case PROCESSING -> "message.veiled.photograph.processing";
            case REJECTED -> "message.veiled.photograph.failed";
        };
        ServerPlayNetworking.send(player, new PhotographResultPayload(session.matchId().value(), exposureId, outcome, message));
    }

    private static void requireEquippedCamera(net.minecraft.server.level.ServerPlayer player,
            GameSession session, java.util.UUID cameraId) {
        var mainHand = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(player.getMainHandItem(), session.matchId().value(), session.items());
        var offhand = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(player.getOffhandItem(), session.matchId().value(), session.items());
        boolean equipped = java.util.stream.Stream.of(mainHand, offhand)
            .anyMatch(item -> item != null && item.kind() == ItemKind.CAMERA && item.id().equals(cameraId)
                && session.items().controls(player.getUUID(), cameraId)
                && item.location() instanceof ItemLocation.Held held && held.playerId().equals(player.getUUID()));
        if (!equipped) throw new IllegalArgumentException("Camera is not equipped");
    }

    private static void requireAimingCamera(net.minecraft.server.level.ServerPlayer player, java.util.UUID cameraId) {
        if (!player.isUsingItem()
                || net.methanium.veiled.item.VeiledItems.kind(player.getUseItem().getItem()) != ItemKind.CAMERA
                || !cameraId.toString().equals(player.getUseItem().get(
                    net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE))) {
            throw new IllegalStateException("Camera is not being aimed");
        }
    }

    private static String captureFailureMessage(RuntimeException failure) {
        if (failure instanceof CameraRejectedException rejected) {
            return switch (rejected.reason()) {
                case NO_LENS -> "screen.veiled.camera.no_lens";
                case NO_FILM -> "screen.veiled.camera.no_film";
                case FILM_EXHAUSTED -> "screen.veiled.camera.film_exhausted";
                case NO_FLASH -> "screen.veiled.camera.no_flash";
                case PHASE_UNAVAILABLE -> "screen.veiled.camera.unavailable";
                case EXPOSURE_PENDING -> "screen.veiled.camera.pending";
            };
        }
        return "screen.veiled.camera.capture_failed";
    }

    public static boolean openCamera(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != ItemKind.CAMERA) return false;
        GameSession session = ServerRuntime.get(player.level().getServer()).session();
        var manager = ServerRuntime.get(player.level().getServer());
        if (!net.methanium.veiled.server.item.MatchPhysicalAccess.participant(manager, session, player)) return false;
        try {
            var item = new net.methanium.veiled.server.item.ItemStackAdapter()
                .validate(stack, session.matchId().value(), session.items());
            int slot = hand == net.minecraft.world.InteractionHand.MAIN_HAND
                ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
            if (item == null || item.kind() != ItemKind.CAMERA
                    || !item.location().equals(new ItemLocation.Held(player.getUUID(), slot))
                    || !session.items().controls(player.getUUID(), item.id())) return false;
            var lens = session.photography().lensForCamera(item.id());
            var filmId = session.items().containers().itemAt(session.items(), item.id(), 1);
            int exposures = filmId == null ? 0 : session.photography().filmState(filmId).remainingExposures();
            var flashId = session.items().containers().itemAt(session.items(), item.id(), 2);
            boolean flashInstalled = flashId != null;
            ServerPlayNetworking.send(player, new OpenCameraPayload(session.matchId().value(), item.id(),
                lens.minimumMm(), lens.maximumMm(), session.photography().focalLengthMm(item.id()), flashInstalled, exposures,
                hand == net.minecraft.world.InteractionHand.MAIN_HAND, filmId != null));
            return true;
        } catch (CameraRejectedException rejected) {
            sendCameraFeedback(player, session, captureFailureMessage(rejected));
            return false;
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Camera opening failed: player={}, hand={}",
                player.getUUID(), hand, failure);
            sendCameraFeedback(player, session, "screen.veiled.camera.capture_failed");
            return false;
        }
    }

    private static void sendCameraFeedback(net.minecraft.server.level.ServerPlayer player,
            GameSession session, String translationKey) {
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.InteractionFeedbackPayload(
            session == null ? null : session.matchId().value(), translationKey,
            net.methanium.veiled.config.VeiledTicks.seconds(3)));
    }

    public static boolean openHeldPhotograph(net.minecraft.server.level.ServerPlayer player,
            net.minecraft.world.InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != ItemKind.PHOTOGRAPH) return false;
        GameSession session = ServerRuntime.get(player.level().getServer()).session();
        if (session == null) {
            rejectPhotograph(player, null, PhotographOpenFailure.NO_MATCH);
            return true;
        }
        var represented = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(stack, session.matchId().value(), session.items());
        java.util.UUID itemId = represented == null ? null : represented.id();
        try {
            var participant = session.findPlayer(player.getUUID());
            if (participant == null) throw new PhotographOpenException(PhotographOpenFailure.NOT_PARTICIPANT);
            if (!net.methanium.veiled.server.item.MatchPhysicalAccess.participant(
                    ServerRuntime.get(player.level().getServer()), session, player)) {
                throw new PhotographOpenException(PhotographOpenFailure.NOT_PARTICIPANT);
            }
            var item = requireEquippedPhotograph(player, session, hand);
            var photo = session.photography().developedPhoto(player.getUUID(), item.id());
            byte[] image = session.photography().readDevelopedPhoto(player.getUUID(), item.id());
            ServerPlayNetworking.send(player, new PhotographViewPayload(session.matchId().value(), item.id(), image,
                photo.dimension(), photo.x(), photo.y(), photo.z(), photo.yaw(), photo.pitch(), photo.phase(),
                photo.targetEntityId()));
        } catch (PhotographOpenException rejected) {
            rejectPhotograph(player, session, rejected.failure());
        } catch (IOException unavailable) {
            net.methanium.veiled.Veiled.LOGGER.error("Photograph image read failed: player={}, match={}, item={}, hand={}",
                player.getUUID(), session.matchId().value(), itemId, hand, unavailable);
            rejectPhotograph(player, session, PhotographOpenFailure.IMAGE_UNAVAILABLE);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Photograph interaction failed: player={}, match={}, item={}, hand={}",
                player.getUUID(), session.matchId().value(), itemId, hand, failure);
            rejectPhotograph(player, session, PhotographOpenFailure.INTERNAL_ERROR);
        }
        return true;
    }

    private static net.methanium.veiled.game.item.MatchItem requireEquippedPhotograph(
            net.minecraft.server.level.ServerPlayer player, GameSession session,
            net.minecraft.world.InteractionHand hand) {
        var stack = player.getItemInHand(hand);
        var item = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(stack, session.matchId().value(), session.items());
        if (item == null) throw new PhotographOpenException(PhotographOpenFailure.INVALID_ITEM);
        if (item.kind() != ItemKind.PHOTOGRAPH) throw new PhotographOpenException(PhotographOpenFailure.NOT_DEVELOPED);
        int slot = hand == net.minecraft.world.InteractionHand.MAIN_HAND
            ? player.getInventory().getSelectedSlot() : net.minecraft.world.entity.player.Inventory.SLOT_OFFHAND;
        if (!item.location().equals(new ItemLocation.Held(player.getUUID(), slot)))
            throw new PhotographOpenException(PhotographOpenFailure.WRONG_LOCATION);
        if (!session.items().controls(player.getUUID(), item.id()))
            throw new PhotographOpenException(PhotographOpenFailure.NOT_AUTHORIZED);
        return item;
    }

    private static void rejectPhotograph(net.minecraft.server.level.ServerPlayer player, GameSession session,
            PhotographOpenFailure failure) {
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.InteractionFeedbackPayload(
            session == null ? null : session.matchId().value(), failure.translationKey(),
            net.methanium.veiled.config.VeiledTicks.seconds(3)));
    }

    private static final class PhotographOpenException extends RuntimeException {
        private final PhotographOpenFailure failure;

        private PhotographOpenException(PhotographOpenFailure failure) {
            this.failure = failure;
        }

        private PhotographOpenFailure failure() { return failure; }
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

    private static GameSession requireSession(net.minecraft.server.MinecraftServer server,
            java.util.UUID matchId, java.util.UUID playerId) {
        GameSession session = ServerRuntime.get(server).session();
        if (session == null || !session.matchId().value().equals(matchId)) throw new IllegalStateException("Match is not active");
        session.requireParticipant(playerId);
        return session;
    }

    private static GameSession requirePhysicalSession(net.minecraft.server.level.ServerPlayer player, java.util.UUID matchId) {
        var manager = ServerRuntime.get(player.level().getServer());
        GameSession session = requireSession(player.level().getServer(), matchId, player.getUUID());
        if (!net.methanium.veiled.server.item.MatchPhysicalAccess.participant(manager, session, player)) {
            throw new IllegalStateException("Item interaction unavailable");
        }
        return session;
    }

    private static void reportFailure(net.minecraft.server.level.ServerPlayer player, String action, Throwable failure) {
        VeiledNetworking.sendFailure(player, action,
            new net.methanium.veiled.server.diagnostic.OperationContext("error.veiled.operation.action", List.of(action)), failure);
    }
}
