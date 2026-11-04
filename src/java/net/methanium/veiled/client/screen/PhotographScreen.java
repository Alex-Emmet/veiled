package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.NativeImage;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.payload.photography.PhotographViewPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.client.renderer.texture.DynamicTexture;
import net.minecraft.network.chat.Component;

public final class PhotographScreen extends Screen {
    private final net.minecraft.resources.Identifier textureId;
    private final int imageWidth;
    private final int imageHeight;
    private boolean released;

    public PhotographScreen(PhotographViewPayload payload) throws java.io.IOException {
        super(Component.translatable("screen.veiled.photograph.title"));
        NativeImage image = NativeImage.read(payload.jpeg());
        imageWidth = image.getWidth();
        imageHeight = image.getHeight();
        textureId = Veiled.id("photograph/" + payload.photoId());
        minecraft.getTextureManager().register(textureId, new DynamicTexture(() -> "veiled photograph", image));
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        int imageWidth = Math.min(width - 40, this.imageWidth);
        int imageHeight = Math.min(height - 80, this.imageHeight);
        double scale = Math.min((double) imageWidth / this.imageWidth, (double) imageHeight / this.imageHeight);
        int drawWidth = (int) (this.imageWidth * scale);
        int drawHeight = (int) (this.imageHeight * scale);
        int x = width / 2 - drawWidth / 2;
        int y = height / 2 - drawHeight / 2;
        graphics.blit(RenderPipelines.GUI_TEXTURED, textureId, x, y, 0, 0,
            drawWidth, drawHeight, this.imageWidth, this.imageHeight, this.imageWidth, this.imageHeight, 0xFFFFFFFF);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 18, 0xFFF2E8D2, false);
        graphics.text(font, Component.translatable("gui.veiled.back"), width / 2 - font.width(Component.translatable("gui.veiled.back")) / 2,
            height - 24, 0xFFCEC9BB, false);
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() {
        releaseTexture();
        minecraft.gui.setScreen(null);
    }

    @Override public boolean keyPressed(net.minecraft.client.input.KeyEvent event) {
        if (super.keyPressed(event)) return true;
        onClose();
        return true;
    }

    @Override public boolean mouseClicked(net.minecraft.client.input.MouseButtonEvent event, boolean doubleClick) {
        if (super.mouseClicked(event, doubleClick)) return true;
        onClose();
        return true;
    }

    @Override public void removed() { releaseTexture(); }
    @Override public boolean isPauseScreen() { return false; }

    private void releaseTexture() {
        if (released) return;
        released = true;
        minecraft.getTextureManager().release(textureId);
    }
}
