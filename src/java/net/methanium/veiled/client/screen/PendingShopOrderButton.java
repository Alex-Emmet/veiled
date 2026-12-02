package net.methanium.veiled.client.screen;

import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.network.chat.Component;
import net.minecraft.world.item.ItemStack;

final class PendingShopOrderButton extends Button {
    private final String definitionId;

    PendingShopOrderButton(int x, int y, ShopViewPayload.Order order, OnPress onPress) {
        super(x, y, 22, 22, Component.translatable("item." + order.definitionId().replace(':', '.')),
            onPress, narration -> narration.get());
        definitionId = order.definitionId();
        active = order.cancellable();
        String tooltipKey = order.cancellable() ? "screen.veiled.shop.cancel_tooltip" : "screen.veiled.shop.preparing_tooltip";
        setTooltip(Tooltip.create(Component.translatable(tooltipKey, getMessage(), order.chargedCoins()).append("\n")
            .append(Component.translatable("screen.veiled.shop.delivery_day", order.deliveryDay()))));
    }

    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(getX(), getY(), getX() + getWidth(), getY() + getHeight(),
            isHoveredOrFocused() ? 0xFF48443C : 0xFF302D28);
        graphics.item(new ItemStack(VeiledItems.get(definitionId)), getX() + 3, getY() + 3);
        if (active && isHoveredOrFocused()) graphics.text(net.minecraft.client.Minecraft.getInstance().font,
            "×", getX() + getWidth() - 7, getY() - 2, 0xFFFFD66B, true);
    }
}
