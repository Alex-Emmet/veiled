package net.methanium.veiled.client.screen;

import net.methanium.veiled.item.VeiledItems;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.network.chat.Component;

final class ShopItemButton extends Button {
    private final String definitionId;
    private final int price;

    ShopItemButton(int x, int y, int width, int height, String definitionId, int price, OnPress onPress) {
        super(x, y, width, height, Component.translatable("item." + definitionId.replace(':', '.')),
            onPress, narration -> narration.get());
        this.definitionId = definitionId;
        this.price = price;
        String suffix = definitionId.substring(definitionId.indexOf(':') + 1);
        setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.shop." + suffix)));
    }

    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        Identifier background = Identifier.withDefaultNamespace(!active ? "widget/button_disabled"
            : isHoveredOrFocused() ? "widget/button_highlighted" : "widget/button");
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, background, getX(), getY(), getWidth(), getHeight());
        graphics.item(new ItemStack(VeiledItems.get(definitionId)), getX() + 4, getY() + (getHeight() - 16) / 2);
        var font = Minecraft.getInstance().font;
        String priceLabel = Integer.toString(price);
        int priceWidth = font.width(priceLabel);
        int textX = getX() + 26;
        int availableWidth = getWidth() - 34 - priceWidth - 12;
        String name = font.plainSubstrByWidth(getMessage().getString(), Math.max(0, availableWidth));
        int textY = getY() + (getHeight() - font.lineHeight) / 2;
        int color = active ? 0xFFFFFFFF : 0xFFA0A0A0;
        graphics.text(font, name, textX, textY, color, false);
        graphics.text(font, priceLabel, getX() + getWidth() - priceWidth - 8, textY, color, false);
    }
}
