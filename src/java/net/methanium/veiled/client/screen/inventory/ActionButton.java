package net.methanium.veiled.client.screen.inventory;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;

final class ActionButton extends Button {
    private static final int PROGRESS_SIZE = 16;
    private final ActionButtonSpec spec;
    private final Identifier icon;
    private net.minecraft.network.chat.Component details;

    ActionButton(UiRect bounds, ActionButtonSpec spec, net.minecraft.network.chat.Component label, Identifier icon, OnPress onPress) {
        super(bounds.left(), bounds.top(), bounds.width(), bounds.height(),
            label, onPress, narration -> spec.narration().copy());
        this.spec = spec;
        this.icon = icon;
        active = spec.enabled();
    }

    net.minecraft.network.chat.Component details() { return details; }
    void details(net.minecraft.network.chat.Component text) {
        details = text;
        setTooltip(net.minecraft.client.gui.components.Tooltip.create(text));
    }

    @Override
    public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        Identifier background = Identifier.withDefaultNamespace(
            !active ? "widget/button_disabled" : isHoveredOrFocused() ? "widget/button_highlighted" : "widget/button");
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, background, getX(), getY(), getWidth(), getHeight());
        var font = Minecraft.getInstance().font;
        TargetProgress progress = spec.progress();
        int counterWidth = progress == null ? 0 : progress.sprite() != null ? PROGRESS_SIZE
            : font.width(progress.selected() + "/" + progress.maximum());
        int iconWidth = icon == null ? 0 : 14;
        if (icon != null) graphics.blit(RenderPipelines.GUI_TEXTURED, icon, getX() + 4, getY() + 4, 0, 0, 12, 12, 12, 12, active ? 0xFFFFFFFF : 0xFFA0A0A0);
        int labelWidth = getWidth() - iconWidth - (counterWidth == 0 ? 8 : counterWidth + 14);
        String label = font.plainSubstrByWidth(getMessage().getString(), Math.max(0, labelWidth));
        graphics.text(font, label, getX() + iconWidth + 4 + (labelWidth - font.width(label)) / 2,
            getY() + (getHeight() - font.lineHeight) / 2, active ? 0xFFFFFFFF : 0xFFA0A0A0, true);
        if (progress != null) {
            int x = getX() + getWidth() - counterWidth - 5;
            if (progress.sprite() != null) {
                int y = getY() + (getHeight() - PROGRESS_SIZE) / 2;
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, progress.sprite(), x + 1, y + 1, PROGRESS_SIZE, PROGRESS_SIZE,
                    active ? 0xFF3F3F3F : 0xFF282828);
                graphics.blitSprite(RenderPipelines.GUI_TEXTURED, progress.sprite(), x, y, PROGRESS_SIZE, PROGRESS_SIZE,
                    active ? 0xFFFFFFFF : 0xFFA0A0A0);
            } else {
                graphics.text(font, progress.selected() + "/" + progress.maximum(), x,
                    getY() + (getHeight() - font.lineHeight) / 2,
                    active ? 0xFFFFFFFF : 0xFFA0A0A0, true);
            }
        }
    }
}
