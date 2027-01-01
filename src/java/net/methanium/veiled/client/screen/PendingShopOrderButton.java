package net.methanium.veiled.client.screen;

import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload.Order;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;

final class PendingShopOrderButton extends Button {
    private static final Identifier CANCEL = Identifier.withDefaultNamespace("container/beacon/cancel");

    PendingShopOrderButton(int x, int y, Order order, boolean retry, OnPress onPress) {
        super(x, y, 20, 20, Component.translatable("item." + order.definitionId().replace(':', '.')),
            onPress, narration -> narration.get());
        var message = retry ? Component.translatable("screen.veiled.shop.result.unresolved")
            : Component.translatable("screen.veiled.shop.cancel_tooltip", getMessage(), order.chargedCoins());
        setTooltip(Tooltip.create(message));
    }

    @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        if (isHoveredOrFocused()) graphics.fill(getX(), getY(), getX() + 20, getY() + 20, 0x33A3261C);
        graphics.blitSprite(RenderPipelines.GUI_TEXTURED, CANCEL, getX() + 1, getY() + 1, 18, 18);
    }
}
