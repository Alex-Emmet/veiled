package net.methanium.veiled.client.screen;

import net.methanium.veiled.client.screen.widgets.GuiTextureLease;

import com.mojang.blaze3d.platform.NativeImage;
import com.mojang.blaze3d.systems.RenderSystem;
import java.util.concurrent.Semaphore;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.client.photography.PhotoDecoder;
import net.methanium.veiled.client.photography.PhotoViewportModel;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;

public final class PhotographScreen extends Screen {
    private static final Semaphore residentTextures = new Semaphore(4);
    private final net.minecraft.resources.Identifier textureId;
    private final GuiTextureLease textureLease;
    private final int imageWidth;
    private final int imageHeight;
    private final Component metadata;
    private boolean released;
    private final PhotoViewportModel viewport;
    private int imageTop;
    private int imageBottom;
    private boolean panning;

    public PhotographScreen(PhotographViewPayload payload, PhotoDecoder.Pixels pixels) {
        super(Component.translatable("screen.veiled.photograph.title"));
        RenderSystem.assertOnRenderThread();
        metadata = Component.translatable("screen.veiled.photograph.metadata", payload.dimension(),
            String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", payload.x(), payload.y(), payload.z()),
            String.format(java.util.Locale.ROOT, "%.1f° / %.1f°", payload.yaw(), payload.pitch()), payload.phase());
        if (!residentTextures.tryAcquire()) throw new IllegalStateException("Photograph viewer textures are busy");
        NativeImage image = null;
        DynamicTexture texture = null;
        try {
            image = new NativeImage(pixels.width(), pixels.height(), false);
            for (int y = 0; y < pixels.height(); y++)
                for (int x = 0; x < pixels.width(); x++) image.setPixel(x, y, pixels.pixel(x, y));
            imageWidth = image.getWidth();
            imageHeight = image.getHeight();
            viewport = new PhotoViewportModel(imageWidth, imageHeight);
            textureId = Veiled.id("photograph/" + java.util.UUID.randomUUID());
            texture = new DynamicTexture(() -> "veiled photograph", image);
            var manager = minecraft.getTextureManager();
            manager.register(textureId, texture);
            textureLease = new GuiTextureLease(() -> {
                try { manager.release(textureId); }
                finally { residentTextures.release(); }
            });
        } catch (RuntimeException | Error failure) {
            try {
                if (texture != null) texture.close();
                else if (image != null) image.close();
            } finally {
                residentTextures.release();
            }
            throw failure;
        }
    }

    @Override protected void init() {
        super.init();
        int footer = Math.max(0, height - 30);
        int gap = 4;
        int cell = Math.max(1, Math.min(100, (width - 32 - 4 * gap) / 5));
        int x = Math.max(0, (width - (cell * 5 + gap * 4)) / 2);
        addRenderableWidget(Button.builder(Component.literal("−"), button -> viewport.zoomAtCenter(1 / 1.2))
            .bounds(x, footer, cell, 20).build());
        addRenderableWidget(Button.builder(Component.literal("+"), button -> viewport.zoomAtCenter(1.2))
            .bounds(x + cell + gap, footer, cell, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.photograph.fit"), button -> viewport.fit())
            .bounds(x + 2 * (cell + gap), footer, cell, 20)
            .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("screen.veiled.photograph.fit"))).build());
        addRenderableWidget(Button.builder(Component.translatable("screen.veiled.photograph.reset"), button -> viewport.resetPosition())
            .bounds(x + 3 * (cell + gap), footer, cell, 20)
            .tooltip(net.minecraft.client.gui.components.Tooltip.create(Component.translatable("screen.veiled.photograph.reset"))).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(x + 4 * (cell + gap), footer, cell, 20).build());
        int metadataLines = Math.min(3, font.split(metadata, Math.max(1, width - 32)).size());
        imageTop = Math.min(footer, 34 + metadataLines * font.lineHeight + font.lineHeight + 4);
        imageBottom = Math.max(imageTop, footer - 4);
        viewport.viewport(Math.min(16, width), imageTop, Math.max(0, width - 32), imageBottom - imageTop);
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        if (imageBottom > imageTop && width > 32) {
            textureLease.retainFor(graphics.guiRenderState);
            graphics.enableScissor(16, imageTop, width - 16, imageBottom);
            try {
                graphics.blit(RenderPipelines.GUI_TEXTURED, textureId, viewport.x(), viewport.y(), 0, 0,
                    viewport.drawWidth(), viewport.drawHeight(), imageWidth, imageHeight, imageWidth, imageHeight, 0xFFFFFFFF);
            } finally {
                graphics.disableScissor();
            }
        }
        if (imageBottom > imageTop && width > 32)
            net.methanium.veiled.client.onboarding.OnboardingExposure.participantTopic(this, "camera.view", textureId);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 18, 0xFFF2E8D2, false);
        var lines = font.split(metadata, Math.max(1, width - 32));
        for (int i = 0; i < Math.min(3, lines.size()); i++)
            graphics.text(font, lines.get(i), 16, 34 + i * font.lineHeight, 0xFFB9B2A1, false);
        graphics.text(font, Component.translatable("screen.veiled.photograph.hint"), 16,
            imageTop - font.lineHeight - 2, 0xFFB9B2A1, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(null);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (viewport.contains(x, y) && vertical != 0) {
            viewport.zoom(Math.pow(1.2, vertical), x, y);
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        if (viewport.contains(event.x(), event.y()) && event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE) {
            panning = true;
            return true;
        }
        return false;
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning) { viewport.pan(dx, dy); return true; }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE) panning = false;
        return super.mouseReleased(event);
    }

    @Override public void tick() {
        if (!minecraft.getWindow().isFocused()) panning = false;
    }

    @Override public void removed() { panning = false; releaseTexture(); }
    @Override public boolean isPauseScreen() { return false; }

    private void releaseTexture() {
        if (released) return;
        released = true;
        textureLease.release();
    }
}
