package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.io.IOException;
import javax.imageio.ImageIO;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;

public final class PhotographScreen extends Screen {
    private final net.minecraft.resources.Identifier textureId;
    private final int imageWidth;
    private final int imageHeight;
    private final Component metadata;
    private boolean released;
    private double zoom = 1.0;
    private double panX;
    private double panY;
    private boolean panning;

    public PhotographScreen(PhotographViewPayload payload) throws IOException {
        super(Component.translatable("screen.veiled.photograph.title"));
        metadata = Component.translatable("screen.veiled.photograph.metadata", payload.dimension(),
            String.format(java.util.Locale.ROOT, "%.1f, %.1f, %.1f", payload.x(), payload.y(), payload.z()),
            String.format(java.util.Locale.ROOT, "%.1f° / %.1f°", payload.yaw(), payload.pitch()), payload.phase());
        NativeImage image = decodeJpeg(payload.jpeg());
        try {
            if (image.getWidth() != 640 || image.getHeight() != 360) {
                throw new IOException("Unexpected photograph dimensions");
            }
            imageWidth = image.getWidth();
            imageHeight = image.getHeight();
            textureId = Veiled.id("photograph/" + payload.photoId());
            minecraft.getTextureManager().register(textureId, new DynamicTexture(() -> "veiled photograph", image));
        } catch (IOException | RuntimeException failure) {
            image.close();
            throw failure;
        }
    }

    private static NativeImage decodeJpeg(byte[] jpeg) throws IOException {
        BufferedImage decoded = ImageIO.read(new ByteArrayInputStream(jpeg));
        if (decoded == null) throw new IOException("Photograph JPEG could not be decoded");
        if (decoded.getWidth() != 640 || decoded.getHeight() != 360) {
            throw new IOException("Unexpected photograph dimensions");
        }
        NativeImage image = new NativeImage(decoded.getWidth(), decoded.getHeight(), false);
        for (int y = 0; y < decoded.getHeight(); y++) {
            for (int x = 0; x < decoded.getWidth(); x++) image.setPixel(x, y, decoded.getRGB(x, y));
        }
        decoded.flush();
        return image;
    }

    @Override protected void init() {
        super.init();
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), button -> onClose())
            .bounds(width / 2 - 50, height - 30, 100, 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        int imageWidth = Math.min(width - 40, this.imageWidth);
        int imageHeight = Math.min(height - 80, this.imageHeight);
        double scale = Math.min((double) imageWidth / this.imageWidth, (double) imageHeight / this.imageHeight) * zoom;
        int drawWidth = (int) (this.imageWidth * scale);
        int drawHeight = (int) (this.imageHeight * scale);
        int x = (int) (width / 2.0 - drawWidth / 2.0 + panX);
        int y = (int) (height / 2.0 - drawHeight / 2.0 + panY);
        graphics.blit(RenderPipelines.GUI_TEXTURED, textureId, x, y, 0, 0,
            drawWidth, drawHeight, this.imageWidth, this.imageHeight, this.imageWidth, this.imageHeight, 0xFFFFFFFF);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 18, 0xFFF2E8D2, false);
        graphics.text(font, metadata, width / 2 - font.width(metadata) / 2, 34, 0xFFB9B2A1, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() {
        minecraft.gui.setScreen(null);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (y < height - 40 && vertical != 0) {
            zoom = Math.clamp(zoom * Math.pow(1.2, vertical), 1.0, 5.0);
            if (zoom == 1.0) { panX = 0; panY = 0; }
            return true;
        }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }

    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (zoom > 1 && event.button() == com.mojang.blaze3d.platform.InputConstants.MOUSE_BUTTON_MIDDLE) {
            panning = true;
            return true;
        }
        return super.mouseClicked(event, doubleClick);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning) {
            panX += dx;
            panY += dy;
            return true;
        }
        return super.mouseDragged(event, dx, dy);
    }

    @Override public boolean mouseReleased(MouseButtonEvent event) {
        panning = false;
        return super.mouseReleased(event);
    }

    @Override public void removed() { releaseTexture(); }
    @Override public boolean isPauseScreen() { return false; }

    private void releaseTexture() {
        if (released) return;
        released = true;
        minecraft.getTextureManager().release(textureId);
    }
}
