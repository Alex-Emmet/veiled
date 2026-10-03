package net.methanium.veiled.client.screen;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class ActionButton extends Button {
    private static final int ATTENTION_BORDER = 0xFFFFC44D;
    private final Identifier icon;
    private final ActionBarVisualState visualState;

    ActionButton(UiRect bounds, ActionBarEntry entry, Identifier icon, OnPress onPress) {
        super(bounds.left(), bounds.top(), bounds.width(), bounds.height(),
            icon == null ? Component.literal(entry.shortLabel()) : Component.empty(), onPress, narration -> narration.get());
        this.icon = icon;
        this.visualState = entry.visualState();
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        Identifier background = Identifier.withDefaultNamespace(
            !active ? "widget/button_disabled" : isHoveredOrFocused() ? "widget/button_highlighted" : "widget/button");
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, background, getX(), getY(), getWidth(), getHeight());
        if (icon != null) {
            int inset = 2;
            graphics.blitSprite(RenderPipelines.GUI_TEXTURED, icon, getX() + inset, getY() + inset,
                getWidth() - inset * 2, getHeight() - inset * 2);
        } else {
            var font = Minecraft.getInstance().font;
            graphics.text(font, getMessage(), getX() + (getWidth() - font.width(getMessage())) / 2,
                getY() + (getHeight() - font.lineHeight) / 2, active ? 0xFFFFFFFF : 0xFFA0A0A0, true);
        }
        if (visualState == ActionBarVisualState.UNRESOLVED || visualState == ActionBarVisualState.BLOCKING_PROMPT) {
            drawAttentionBorder(graphics);
        }
    }

    private void drawAttentionBorder(GuiGraphicsExtractor graphics) {
        int left = getX();
        int top = getY();
        int right = getX() + getWidth();
        int bottom = getY() + getHeight();
        graphics.fill(left, top, right, top + 1, ATTENTION_BORDER);
        graphics.fill(left, bottom - 1, right, bottom, ATTENTION_BORDER);
        graphics.fill(left, top, left + 1, bottom, ATTENTION_BORDER);
        graphics.fill(right - 1, top, right, bottom, ATTENTION_BORDER);
    }
}
