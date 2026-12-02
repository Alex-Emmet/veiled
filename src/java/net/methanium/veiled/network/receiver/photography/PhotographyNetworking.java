package net.methanium.veiled.network.receiver.photography;

import net.methanium.veiled.game.items.item.transaction.ItemCommitFailureException;

import net.methanium.veiled.network.receiver.common.ParticipantRequestRoute;
import net.methanium.veiled.network.receiver.common.ParticipantSessionAccess;

import net.methanium.veiled.game.items.item.model.*;
import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.network.VeiledNetworking;
import net.methanium.veiled.network.*;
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


import java.util.List;
import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.items.item.model.ItemKind;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.photography.CameraRejectedException;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload;
import net.methanium.veiled.network.payload.photography.CancelCameraExposurePayload;
import net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload;
import net.methanium.veiled.network.payload.photography.CameraExposurePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.network.payload.photography.PhotographOutcome;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.methanium.veiled.network.payload.photography.RequestPhotographViewPayload;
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
        PayloadTypeRegistry.serverboundPlay().register(RequestPhotographViewPayload.TYPE, RequestPhotographViewPayload.CODEC);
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
        ServerPlayNetworking.registerGlobalReceiver(RequestPhotographViewPayload.TYPE, (payload, context) -> {
            var manager = ServerRuntime.get(context.server());
            if (manager.participantNetwork().admit(context.server(), context.player(),
                    net.methanium.veiled.server.connection.network.ParticipantNetworkRuntime.Traffic.READ)) {
                openHeldPhotograph(context.player(), payload);
            }
        });
        ParticipantRequestRoute.PHOTO_STATUS.register((payload, context) -> {
                var player = context.player();
                try {
                    GameSession session = ParticipantSessionAccess.require(context.server(), payload.matchId(), player.getUUID());
                    reconcileExposure(player, session, payload.exposureId(), false);
                } catch (RuntimeException failure) {
                    // A failed status lookup is not evidence that an exposure failed.
                    VeiledNetworking.sendFailure(player, "upload_photograph", failure);
                }
            });
        ParticipantRequestRoute.EXPOSURE_CANCEL.register((payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ParticipantSessionAccess.require(context.server(), payload.matchId(), player.getUUID());
                reconcileExposure(player, session, payload.exposureId(), true);
            } catch (RuntimeException failure) {
                VeiledNetworking.sendFailure(player, "cancel_camera_exposure", failure);
            }
        });
        ParticipantRequestRoute.CAPTURE_CANCEL.register((payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ParticipantSessionAccess.require(context.server(), payload.matchId(), player.getUUID());
                var exposure = session.itemOperations().cancelExposureRequest(player.getUUID(), payload.requestId());
                if (exposure == null || session.photography().exposure(exposure.exposureId()).status()
                        == net.methanium.veiled.game.items.photography.ExposureStatus.CANCELLED) {
                    ServerPlayNetworking.send(player, new CameraCaptureRejectedPayload(payload.matchId(),
                        payload.requestId(), payload.cameraId(), "screen.veiled.camera.capture_failed"));
                } else {
                    ServerPlayNetworking.send(player, new CameraExposurePayload(payload.matchId(), payload.requestId(),
                        exposure.cameraId(), exposure.exposureId(), exposure.focalLengthMm()));
                    reconcileExposure(player, session, exposure.exposureId(), false);
                }
            } catch (RuntimeException failure) {
                VeiledNetworking.sendFailure(player, "cancel_camera_capture", failure);
            }
        });
        ParticipantRequestRoute.CAMERA_CAPTURE.register((payload, context) -> {
            var player = context.player();
            try {
                GameSession session = ParticipantSessionAccess.requirePhysical(player, payload.matchId());
                requireEquippedCamera(player, session, payload.cameraId());
                requireAimingCamera(player, payload.cameraId());
                if (!net.methanium.veiled.game.items.item.transaction.ItemRequestIds.timed(payload.requestId()))
                    throw new IllegalArgumentException("Invalid item request identity");
                var exposure = session.itemOperations().beginExposure(player.getUUID(), payload.requestId(),
                    payload.cameraId(), payload.focalLengthMm(), payload.flash(), session.phase(),
                    session.currentTick());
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
                VeiledNetworking.sendFailure(player, "camera_capture", failure);
            }
        });
        ParticipantRequestRoute.PHOTO_UPLOAD.register((payload, context) -> {
            var player = context.player();
            var manager = ServerRuntime.get(context.server());
            GameSession session = null;
            try {
                session = ParticipantSessionAccess.require(context.server(), payload.matchId(), player.getUUID());
                if (manager.matchFaulted()) {
                    VeiledNetworking.sendFailure(player, "upload_photograph", "MATCH_FAULTED");
                    return;
                }
                var preparation = session.itemOperations().prepareUpload(player.getUUID(), payload.exposureId(),
                    session.currentTick());
                if (preparation instanceof net.methanium.veiled.game.items.photography.UploadPreparation.Start start) {
                    var prepared = start.reservation();
                    var lease = (net.methanium.veiled.server.photography.PhotoStorageLease) session.photography().repository();
                    GameSession expected = session;
                    var spatial = manager.spatialContexts().current(player);
                    try {
                        lease.write(prepared.photoId(), prepared.photographer(), payload.jpeg(), prepared.filmType(), (stored, failure) -> {
                            if (manager.session() != expected
                                    || context.server().getPlayerList().getPlayer(prepared.photographer()) != player
                                    || !manager.spatialContexts().current(player).equals(spatial)
                                    || expected.findPlayer(prepared.photographer()) == null) {
                                expected.photography().releaseUploadReservation(prepared);
                                expected.photography().cancelExposure(prepared.photographer(), prepared.exposureId());
                                if (stored != null) lease.discard(prepared.photoId());
                                return;
                            }
                            if (manager.matchFaulted()) return;
                            try {
                                if (failure != null) {
                                    expected.photography().releaseUploadReservation(prepared);
                                    Throwable cause = failure instanceof java.util.concurrent.CompletionException
                                        ? failure.getCause() : failure;
                                    if (cause instanceof IllegalArgumentException) {
                                        expected.itemOperations().cancelExposure(prepared.photographer(), prepared.exposureId());
                                    }
                                } else if (expected.photography().acceptStoredImage(prepared, stored, expected.currentTick())) {
                                    if (manager.playerInputsAllowed(expected)) {
                                        try {
                                            expected.itemOperations().commitStoredExposure(prepared.photographer(),
                                                prepared.exposureId(), expected.currentTick());
                                        } catch (ItemCommitFailureException fault) {
                                            throw fault;
                                        } catch (RuntimeException rejected) {
                                            net.methanium.veiled.Veiled.LOGGER.error("Photograph commit failed", rejected);
                                        }
                                    }
                                } else {
                                    lease.discard(prepared.photoId());
                                }
                                reconcileExposure(player, expected, prepared.exposureId(), false);
                            } catch (ItemCommitFailureException fault) {
                                manager.recordItemCommitFault(expected, fault);
                                VeiledNetworking.sendFailure(player, "upload_photograph", fault);
                            }
                        });
                    } catch (RuntimeException rejected) {
                        session.photography().releaseUploadReservation(prepared);
                    }
                } else if (preparation instanceof net.methanium.veiled.game.items.photography.UploadPreparation.Stored
                        && ServerRuntime.get(context.server()).playerInputsAllowed(session)) {
                    session.itemOperations().commitStoredExposure(player.getUUID(), payload.exposureId(),
                        session.currentTick());
                }
                reconcileExposure(player, session, payload.exposureId(), false);
            } catch (ItemCommitFailureException fault) {
                ServerRuntime.get(context.server()).recordItemCommitFault(session, fault);
                VeiledNetworking.sendFailure(player, "upload_photograph", fault);
            } catch (RuntimeException failure) {
                if (session != null) {
                    try { reconcileExposure(player, session, payload.exposureId(), false); return; }
                    catch (RuntimeException ignored) { }
                }
                ServerPlayNetworking.send(player, new PhotographResultPayload(payload.matchId(), payload.exposureId(),
                    PhotographOutcome.REJECTED, "message.veiled.photograph.failed"));
            }
        });
    }

    private static void reconcileExposure(net.minecraft.server.level.ServerPlayer player,
            GameSession session, java.util.UUID exposureId, boolean cancel) {
        var manager = ServerRuntime.get(player.level().getServer());
        if (manager.session() == session && manager.matchFaulted()) {
            throw new net.methanium.veiled.game.session.error.GameRuleException("MATCH_FAULTED");
        }
        net.methanium.veiled.game.items.photography.ExposureRecord exposure;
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
        if (cancel && exposure.status() == net.methanium.veiled.game.items.photography.ExposureStatus.RESERVED) {
            session.itemOperations().cancelExposure(player.getUUID(), exposureId);
            exposure = session.photography().exposure(exposureId);
        }
        PhotographOutcome outcome = switch (exposure.status()) {
            case COMMITTED -> PhotographOutcome.SAVED;
            case RESERVED -> session.photography().uploadProcessing(exposureId)
                ? PhotographOutcome.PROCESSING : PhotographOutcome.UPLOAD_REQUIRED;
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
        if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.mutation(manager, session, player)) return false;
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
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload(
            session == null ? null : session.matchId().value(), translationKey,
            net.methanium.veiled.config.model.VeiledTicks.seconds(3)));
    }

    private static void openHeldPhotograph(net.minecraft.server.level.ServerPlayer player,
            RequestPhotographViewPayload request) {
        var hand = request.hand();
        var stack = player.getItemInHand(hand);
        if (net.methanium.veiled.item.VeiledItems.kind(stack.getItem()) != ItemKind.PHOTOGRAPH
                || !stack.isItemEnabled(player.level().enabledFeatures()) || player.getCooldowns().isOnCooldown(stack)) return;
        GameSession session = ServerRuntime.get(player.level().getServer()).session();
        if (session == null) {
            rejectPhotograph(player, null, PhotographOpenFailure.NO_MATCH);
            return;
        }
        var represented = new net.methanium.veiled.server.item.ItemStackAdapter()
            .validate(stack, session.matchId().value(), session.items());
        java.util.UUID itemId = represented == null ? null : represented.id();
        try {
            var participant = session.findPlayer(player.getUUID());
            if (participant == null) throw new PhotographOpenException(PhotographOpenFailure.NOT_PARTICIPANT);
            if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.participant(
                    ServerRuntime.get(player.level().getServer()), session, player)) {
                throw new PhotographOpenException(PhotographOpenFailure.NOT_PARTICIPANT);
            }
            var item = requireEquippedPhotograph(player, session, hand);
            var photo = session.photography().developedPhoto(player.getUUID(), item.id());
            readPhotograph(player, session, item.id(), photo, request);
        } catch (PhotographOpenException rejected) {
            rejectPhotograph(player, session, rejected.failure());
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Photograph interaction failed: player={}, match={}, item={}, hand={}",
                player.getUUID(), session.matchId().value(), itemId, hand, failure);
            rejectPhotograph(player, session, PhotographOpenFailure.INTERNAL_ERROR);
        }
    }

    private static net.methanium.veiled.game.items.item.model.MatchItem requireEquippedPhotograph(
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
        ServerPlayNetworking.send(player, new net.methanium.veiled.network.payload.gameplay.feedback.InteractionFeedbackPayload(
            session == null ? null : session.matchId().value(), failure.translationKey(),
            net.methanium.veiled.config.model.VeiledTicks.seconds(3)));
    }

    private static final class PhotographOpenException extends RuntimeException {
        private final PhotographOpenFailure failure;

        private PhotographOpenException(PhotographOpenFailure failure) {
            this.failure = failure;
        }

        private PhotographOpenFailure failure() { return failure; }
    }

    private static void readPhotograph(net.minecraft.server.level.ServerPlayer player, GameSession session,
            java.util.UUID itemId, net.methanium.veiled.game.items.photography.PhotoRecord photo,
            RequestPhotographViewPayload request) {
        var server = player.level().getServer();
        var manager = ServerRuntime.get(server);
        var spatial = manager.spatialContexts().current(player);
        var lease = (net.methanium.veiled.server.photography.PhotoStorageLease) session.photography().repository();
        lease.readAsync(photo.photoId(), photo.contentHash(), (image, failure) -> {
            if (manager.session() != session
                    || server.getPlayerList().getPlayer(player.getUUID()) != player
                    || !manager.spatialContexts().current(player).equals(spatial)
                    || session.findPlayer(player.getUUID()) == null) return;
            try {
                if (!net.methanium.veiled.server.item.physical.MatchPhysicalAccess.participant(manager, session, player)) return;
                if (!requireEquippedPhotograph(player, session, request.hand()).id().equals(itemId)) return;
                if (!session.photography().developedPhoto(player.getUUID(), itemId).equals(photo)) return;
                if (failure != null) {
                    rejectPhotograph(player, session, PhotographOpenFailure.IMAGE_UNAVAILABLE);
                    return;
                }
                ServerPlayNetworking.send(player, new PhotographViewPayload(session.matchId().value(), request.requestId(), itemId, image,
                    photo.dimension(), photo.x(), photo.y(), photo.z(), photo.yaw(), photo.pitch(), photo.phase(),
                    photo.targetEntityId()));
            } catch (RuntimeException stale) {
                // Access changed while the read was in progress.
            }
        });
    }






}
