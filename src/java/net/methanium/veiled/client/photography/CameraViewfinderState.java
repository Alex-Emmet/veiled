package net.methanium.veiled.client.photography;

import net.methanium.veiled.client.network.ClientItemRequestIds;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.*;

import java.util.UUID;
import net.fabricmc.fabric.api.client.rendering.v1.hud.HudElementRegistry;
import net.fabricmc.fabric.api.client.rendering.v1.hud.VanillaHudElements;
import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.item.CameraController;
import net.methanium.veiled.client.item.CameraProjection;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.minecraft.client.Minecraft;
import net.minecraft.network.chat.Component;

public final class CameraViewfinderState {
    private static CameraController controller;
    private static boolean flashInstalled;
    private static boolean flashEnabled;
    private static int filmExposures;
    private static boolean filmInstalled;
    private static boolean aiming;
    private static net.minecraft.world.InteractionHand activeHand = net.minecraft.world.InteractionHand.MAIN_HAND;
    private static UUID pendingRequestId;
    private static boolean pendingFlash;
    private static int pendingTicks;
    private static boolean cancellationUnresolved;
    private static int flashOverlayTicks;
    private static final java.util.LinkedHashMap<UUID, Double> focalPreferences = new java.util.LinkedHashMap<>();
    private static final java.util.LinkedHashMap<UUID, Boolean> flashPreferences = new java.util.LinkedHashMap<>();

    private CameraViewfinderState() {}

    public static void register() {
        net.methanium.veiled.client.photography.ClientCaptureOperations.register();
        ClientTickEvents.END_CLIENT_TICK.register(CameraViewfinderState::tick);
        HudElementRegistry.attachElementBefore(VanillaHudElements.CHAT, Veiled.id("camera_viewfinder"),
            (graphics, delta) -> render(Minecraft.getInstance(), graphics));
    }

    public static void configure(OpenCameraPayload payload) {
        activeHand = payload.mainHand() ? net.minecraft.world.InteractionHand.MAIN_HAND
            : net.minecraft.world.InteractionHand.OFF_HAND;
        if (controller == null || !controller.cameraId().equals(payload.cameraId())
                || !controller.matchId().equals(payload.matchId())) {
            rememberFocalLength();
            double initialFocalLength = focalPreferences.getOrDefault(payload.cameraId(), payload.focalLengthMm());
            controller = new CameraController(payload.matchId(), payload.cameraId(),
                payload.minFocalLength(), payload.maxFocalLength(), initialFocalLength);
        }
        flashInstalled = payload.flashInstalled();
        filmExposures = payload.filmExposures();
        filmInstalled = payload.filmInstalled();
        flashEnabled = flashInstalled && flashPreferences.getOrDefault(payload.cameraId(), false);
    }

    public static boolean isAiming() { return aiming && controller != null; }
    public static boolean isCameraUseActive(Minecraft client) {
        return client.player != null && client.player.isUsingItem()
            && net.methanium.veiled.item.VeiledItems.kind(client.player.getUseItem().getItem())
                == net.methanium.veiled.game.items.item.model.ItemKind.CAMERA;
    }
    public static boolean isPending(UUID requestId) {
        return requestId != null && requestId.equals(pendingRequestId);
    }

    public static boolean toggleFlash() {
        if (!isAiming() || !flashInstalled || controller.exposurePending()) return false;
        flashEnabled = !flashEnabled;
        flashPreferences.put(controller.cameraId(), flashEnabled);
        while (flashPreferences.size() > 64) flashPreferences.remove(flashPreferences.keySet().iterator().next());
        return true;
    }

    public static boolean shutter(Minecraft client) {
        if (net.methanium.veiled.client.editor.navigation.PathEditorInput.suppressesAttack(client)) return false;
        if (controller == null || !isAiming(client)) return false;
        if (controller.exposurePending()) {
            if (controller.pendingExposureId() != null) {
                return ClientCaptureOperations.retry(controller.matchId(), controller.pendingExposureId());
            }
            if (cancellationUnresolved) {
                cancelPendingRequest();
                return true;
            }
            return false;
        }
        var view = ClientGameState.view();
        if (view == null) {
            ClientPhotographCapture.viewClientMessage("screen.veiled.camera.unavailable");
            return true;
        }
        if (filmExposures < 1) {
            ClientPhotographCapture.viewClientMessage(filmInstalled
                ? "screen.veiled.camera.film_exhausted" : "screen.veiled.camera.no_film");
            return true;
        }
        UUID requestId = ClientItemRequestIds.create();
        pendingRequestId = requestId;
        cancellationUnresolved = false;
        pendingFlash = flashEnabled;
        pendingTicks = 0;
        controller.reserveExposure();
        ClientPhotographCapture.captureAtShutter(new CameraCapturePayload(controller.matchId(), requestId,
            controller.cameraId(), controller.focalLengthMm(), flashEnabled));
        return true;
    }

    public static void exposureGranted(net.methanium.veiled.network.payload.photography.CameraExposurePayload payload) {
        if (!matches(payload.matchId(), payload.cameraId()) || !payload.requestId().equals(pendingRequestId)) {
            ClientPhotographCapture.exposureGranted(payload);
            return;
        }
        if (payload.exposureId().equals(controller.pendingExposureId())) return;
        controller.exposureGranted(payload.exposureId());
        pendingTicks = 0;
        if (pendingFlash) flashOverlayTicks = 2;
        ClientPhotographCapture.exposureGranted(payload);
    }

    public static void captureRejected(net.methanium.veiled.network.payload.photography.CameraCaptureRejectedPayload payload) {
        if (!matches(payload.matchId(), payload.cameraId()) || !payload.requestId().equals(pendingRequestId)) return;
        controller.requestFailed();
        if ("screen.veiled.camera.no_flash".equals(payload.message())) {
            flashInstalled = false;
            flashEnabled = false;
            flashPreferences.put(controller.cameraId(), false);
        }
        pendingFlash = false;
        pendingRequestId = null;
        pendingTicks = 0;
        ClientPhotographCapture.captureRejected(payload.requestId());
        ClientPhotographCapture.viewClientMessage(payload.message());
    }

    public static void photographResult(net.methanium.veiled.network.payload.photography.PhotographResultPayload payload) {
        if (controller == null || !controller.matchId().equals(payload.matchId())) return;
        if (payload.outcome() == net.methanium.veiled.network.payload.photography.PhotographOutcome.PROCESSING
                || payload.outcome() == net.methanium.veiled.network.payload.photography.PhotographOutcome.UPLOAD_REQUIRED) {
            return;
        }
        boolean matchingExposure = payload.exposureId().equals(controller.pendingExposureId());
        controller.exposureFinished(payload.exposureId());
        if (!matchingExposure) return;
        pendingRequestId = null;
        pendingTicks = 0;
        pendingFlash = false;
        if (payload.outcome() == net.methanium.veiled.network.payload.photography.PhotographOutcome.SAVED)
            filmExposures = Math.max(0, filmExposures - 1);
    }

    public static void scroll(double amount) {
        if (isAiming() && amount != 0) {
            double steps = Math.copySign(Math.max(1.0, controller.focalLengthMm() * 0.05), amount);
            controller.scroll(steps);
            rememberFocalLength();
        }
    }

    public static float adjustFov(float vanillaFov) {
        if (!isAiming()) return vanillaFov;
        return (float) net.methanium.veiled.client.item.CameraCaptureRenderer.verticalFovDegrees(
            controller.focalLengthMm(), 16, 9);
    }

    public static void clear() {
        rememberFocalLength();
        controller = null;
        flashInstalled = false;
        flashEnabled = false;
        filmExposures = 0;
        filmInstalled = false;
        aiming = false;
        pendingRequestId = null;
        pendingTicks = 0;
        pendingFlash = false;
    }

    public static void matchEnded(UUID matchId) {
        if (controller != null && controller.matchId().equals(matchId)) clear();
        flashPreferences.clear();
    }

    private static void rememberFocalLength() {
        if (controller == null) return;
        focalPreferences.put(controller.cameraId(), controller.focalLengthMm());
        while (focalPreferences.size() > 64) focalPreferences.remove(focalPreferences.keySet().iterator().next());
    }

    private static void tick(Minecraft client) {
        if (flashOverlayTicks > 0) flashOverlayTicks--;
        if (controller == null) { aiming = false; return; }
        if (client.player == null || client.level == null || client.gui.screen() != null
                || !ClientGameState.inGame() || !ClientGameState.view().matchId().equals(controller.matchId())
                || !holdsCamera(client, controller.cameraId())) {
            clear();
            return;
        }
        if (controller.awaitingExposureId() && pendingTicks >= 0 && ++pendingTicks > 100) cancelPendingRequest();
        aiming = isAiming(client);
    }

    private static void cancelPendingRequest() {
        UUID request = pendingRequestId;
        if (request == null) return;
        pendingTicks = -1;
        cancellationUnresolved = false;
        var match = controller.matchId();
        net.methanium.veiled.client.network.ClientParticipantRequests.complete(match, request,
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family.CAMERA_CAPTURE);
        var cancel = new net.methanium.veiled.network.payload.photography.CancelCameraCaptureRequestPayload(
            match, request, controller.cameraId());
        var submission = net.methanium.veiled.client.network.ClientParticipantRequests.send(
            net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family.CAPTURE_CANCEL,
            match, request, cancel, () -> cancellationUnresolved(request));
        if (!submission.submitted()) cancellationUnresolved(request);
    }

    private static void cancellationUnresolved(UUID request) {
        if (!isPending(request) || !controller.awaitingExposureId()) return;
        cancellationUnresolved = true;
        ClientPhotographCapture.viewClientMessage("screen.veiled.camera.outcome_unknown");
    }

    private static boolean isAiming(Minecraft client) {
        return client.player != null && client.options.getCameraType().isFirstPerson()
            && client.getCameraEntity() == client.player
            && client.player.isUsingItem()
            && client.player.getUsedItemHand() == activeHand
            && matchesStack(client.player.getUseItem(), controller.cameraId());
    }

    private static boolean holdsCamera(Minecraft client, UUID cameraId) {
        return matchesStack(activeHand == net.minecraft.world.InteractionHand.MAIN_HAND
            ? client.player.getMainHandItem() : client.player.getOffhandItem(), cameraId);
    }

    private static boolean matchesStack(net.minecraft.world.item.ItemStack stack, UUID cameraId) {
        if (stack.isEmpty() || net.methanium.veiled.item.VeiledItems.kind(stack.getItem())
                != net.methanium.veiled.game.items.item.model.ItemKind.CAMERA) return false;
        String identity = stack.get(net.methanium.veiled.item.VeiledItems.ITEM_INSTANCE);
        return identity != null && cameraId.toString().equals(identity);
    }

    private static boolean matches(UUID matchId, UUID cameraId) {
        return controller != null && controller.matchId().equals(matchId) && controller.cameraId().equals(cameraId);
    }

    public static void localCaptureFailed(UUID requestId) {
        if (requestId != null && requestId.equals(pendingRequestId) && controller != null) {
            controller.requestFailed();
            pendingRequestId = null;
            pendingFlash = false;
            pendingTicks = 0;
        }
    }

    private static void render(Minecraft client, net.minecraft.client.gui.GuiGraphicsExtractor graphics) {
        if (!isAiming() || client.player == null) return;
        int width = graphics.guiWidth();
        int height = graphics.guiHeight();
        if (flashOverlayTicks > 0) graphics.fill(0, 0, width, height, 0x48FFFFFF);
        int color = 0xE6F0E8DA;
        var frame = CameraProjection.centeredFrame(width, height, 16, 9);
        int left = frame.x();
        int top = frame.y();
        int right = left + frame.width();
        int bottom = top + frame.height();
        graphics.fill(0, 0, left, height, 0x54000000);
        graphics.fill(right, 0, width, height, 0x54000000);
        graphics.fill(left, 0, right, top, 0x54000000);
        graphics.fill(left, bottom, right, height, 0x54000000);
        int marker = Math.max(8, Math.min(frame.width(), frame.height()) / 10);
        graphics.fill(left, top, left + marker, top + 2, color);
        graphics.fill(left, top, left + 2, top + marker, color);
        graphics.fill(right - marker, top, right, top + 2, color);
        graphics.fill(right - 2, top, right, top + marker, color);
        graphics.fill(left, bottom - 2, left + marker, bottom, color);
        graphics.fill(left, bottom - marker, left + 2, bottom, color);
        graphics.fill(right - marker, bottom - 2, right, bottom, color);
        graphics.fill(right - 2, bottom - marker, right, bottom, color);
        int y = height - 52;
        Component focal = Component.translatable("screen.veiled.camera.focal",
            String.format(java.util.Locale.ROOT, "%.0f", controller.focalLengthMm()));
        Component film = Component.translatable("screen.veiled.camera.film_count", filmExposures);
        graphics.text(client.font, focal, width - client.font.width(focal) - 10, y, color, true);
        graphics.text(client.font, film, 10, y, color, true);
        if (flashInstalled) {
            Component flash = Component.translatable(flashEnabled
                ? "screen.veiled.camera.flash_on" : "screen.veiled.camera.flash_off");
            graphics.text(client.font, flash, 10, y - 13, color, true);
            if (!controller.exposurePending()) {
                Component hint = Component.translatable("screen.veiled.camera.flash_hint",
                    client.options.keySwapOffhand.getTranslatedKeyMessage());
                graphics.text(client.font, hint, 10, y - 26, color, true);
            }
        }
        Component shoot = Component.translatable(controller.exposurePending()
            ? "screen.veiled.camera.pending" : "screen.veiled.camera.shoot_hint");
        Component title = Component.translatable("screen.veiled.camera.viewfinder");
        graphics.text(client.font, title, width / 2 - client.font.width(title) / 2, 12, color, true);
        graphics.text(client.font, shoot, width / 2 - client.font.width(shoot) / 2, height - 19, color, true);
        if (filmExposures > 0 && !controller.exposurePending())
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(null, "camera.capture", controller.cameraId());
    }
}
