package net.methanium.veiled.client.voice;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class VoiceIconButton extends Button {
    private Identifier texture;

    VoiceIconButton(int x, int y, int width, Component message, Identifier texture, OnPress action) {
        super(x, y, width, 20, message, action, narration -> narration.get());
        this.texture = texture;
    }

    void texture(Identifier texture) { this.texture = texture; }

    @Override public void extractContents(GuiGraphicsExtractor g, int mouseX, int mouseY, float delta) {
        var background = Identifier.withDefaultNamespace(!active ? "widget/button_disabled"
            : isHoveredOrFocused() ? "widget/button_highlighted" : "widget/button");
        g.blitSprite(RenderPipelines.GUI_TEXTURED, background, getX(), getY(), getWidth(), getHeight());
        g.blit(RenderPipelines.GUI_TEXTURED, texture, getX() + (getWidth() - 16) / 2,
            getY() + (getHeight() - 16) / 2, 0, 0, 16, 16, 16, 16, 16, 16,
            active ? 0xFFFFFFFF : 0xFF909090);
    }
}
