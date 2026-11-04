package net.methanium.veiled.client.screen;

import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.payload.photography.CameraCapturePayload;
import net.methanium.veiled.network.payload.photography.OpenCameraPayload;
import net.methanium.veiled.network.payload.photography.PhotographResultPayload;
import net.methanium.veiled.client.item.CameraController;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class CameraScreen extends Screen {
    private final OpenCameraPayload camera;
    private final CameraController controller;
    private boolean waiting;
    private boolean flash;
    private Component status = Component.translatable("screen.veiled.camera.ready");
    private Button capture;

    public CameraScreen(OpenCameraPayload camera) {
        super(Component.translatable("screen.veiled.camera.title"));
        this.camera = camera;
        controller = new CameraController(camera.matchId(), camera.cameraId(), camera.minFocalLength(),
            camera.maxFocalLength());
    }

    @Override protected void init() {
        int left = width / 2 - 120;
        addRenderableWidget(Button.builder(Component.literal("−"), ignored -> setFocal(controller.focalLengthMm() - 1))
            .bounds(left, height / 2 - 12, 35, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+"), ignored -> setFocal(controller.focalLengthMm() + 1))
            .bounds(left + 205, height / 2 - 12, 35, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.camera.flash_toggle"), ignored -> flash = !flash)
            .bounds(left, height / 2 - 42, 240, 20).build());
        capture = Button.builder(Component.translatable("screen.veiled.camera.capture"), ignored -> requestCapture())
            .bounds(left, height / 2 + 24, 240, 20).build();
        addRenderableWidget(capture);
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(left, height / 2 + 54, 240, 20).build());
    }

    public void uploadResult(PhotographResultPayload payload) {
        if (!payload.matchId().equals(camera.matchId())) return;
        waiting = false;
        controller.exposureFinished(payload.exposureId());
        status = Component.translatable(payload.message());
        if (capture != null) capture.active = true;
    }

    private void setFocal(double next) { controller.setFocalLength(next); }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (vertical == 0) return true;
        controller.scroll(Math.signum(vertical));
        return true;
    }

    private void requestCapture() {
        if (waiting) return;
        waiting = true;
        controller.reserveExposure();
        status = Component.translatable("screen.veiled.camera.exposing");
        capture.active = false;
        minecraft.gui.setScreen(null);
        ClientPlayNetworking.send(new CameraCapturePayload(camera.matchId(), java.util.UUID.randomUUID(),
            camera.cameraId(), controller.focalLengthMm(), flash));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        graphics.fill(width / 2 - 145, height / 2 - 80, width / 2 + 145, height / 2 + 100, 0xF02A2925);
        graphics.text(font, title, width / 2 - font.width(title) / 2, height / 2 - 62, 0xFFF2E8D2, false);
        Component focal = Component.translatable("screen.veiled.camera.focal",
            String.format(java.util.Locale.ROOT, "%.0f", controller.focalLengthMm()));
        graphics.text(font, focal, width / 2 - font.width(focal) / 2, height / 2 - 6, 0xFFFFD66B, false);
        graphics.text(font, status, width / 2 - font.width(status) / 2, height / 2 + 82, 0xFFCEC9BB, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() { minecraft.gui.setScreen(null); }
    @Override public boolean isPauseScreen() { return false; }
}
