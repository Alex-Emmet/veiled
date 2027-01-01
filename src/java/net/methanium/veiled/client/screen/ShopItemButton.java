package net.methanium.veiled.client.screen;

import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload.Offer;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class ShopItemButton extends Button {
    private final ItemStack stack;
    private final String price;
    private final boolean selected, affordable;

    ShopItemButton(int x, int y, Offer offer, boolean selected, boolean affordable, OnPress onPress) {
        super(x, y, 34, 36, Component.translatable("item." + offer.definitionId().replace(':', '.')),
            onPress, narration -> narration.get());
        this.selected = selected;
        this.affordable = affordable;
        stack = new ItemStack(VeiledItems.get(offer.definitionId()));
        price = Integer.toString(offer.price());
        String suffix = offer.definitionId().substring(offer.definitionId().indexOf(':') + 1);
        setTooltip(Tooltip.create(getMessage().copy().append("\n").append(Component.translatable("tooltip.veiled.shop." + suffix))));
    }

    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        int x = getX(), y = getY();
        graphics.fill(x, y, x + 34, y + 36, isHoveredOrFocused() ? 0xFFFFFFFF : selected ? 0xFFFFDA78 : 0xFF170F0B);
        graphics.fill(x + 1, y + 1, x + 33, y + 35, selected ? 0xFF805731 : 0xFF624731);
        graphics.fill(x + 2, y + 2, x + 32, y + 33, selected ? 0xFF4E3424 : 0xFF261B15);
        graphics.item(stack, x + 9, y + 5);
        var font = Minecraft.getInstance().font;
        graphics.text(font, price, x + 17 - font.width(price) / 2, y + 23, affordable ? 0xFFFFDA78 : 0xFFFF9274, false);
    }
}
