package net.methanium.veiled.client.screen;

import java.util.UUID;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientShopState;
import net.methanium.veiled.network.payload.gameplay.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.PlaceShopOrderPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class ShopScreen extends Screen {
    private static final int ROW_HEIGHT = 25;
    private int offset;
    private int visibleRows;

    public ShopScreen() { super(Component.translatable("screen.veiled.shop.title")); }
    @Override protected void init() { rebuild(); }
    public void refresh() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        var view = ClientShopState.view();
        if (view == null) return;
        int panelWidth = Math.min(400, width - 24);
        int left = (width - panelWidth) / 2;
        int contentLeft = left + 8;
        int contentWidth = panelWidth - 16;
        int iconSize = 22;
        int iconGap = 3;
        int columns = Math.max(1, contentWidth / (iconSize + iconGap));
        int pendingRows = Math.max(1, (view.pendingOrders().size() + columns - 1) / columns);
        int pendingTop = 88;
        int productsTop = pendingTop + pendingRows * (iconSize + iconGap) + 17;
        int footerHeight = 54;
        visibleRows = Math.max(0, (height - footerHeight - productsTop) / ROW_HEIGHT);
        offset = Math.max(0, Math.min(offset, Math.max(0, view.offers().size() - visibleRows)));

        for (int index = 0; index < view.pendingOrders().size(); index++) {
            var order = view.pendingOrders().get(index);
            int x = contentLeft + (index % columns) * (iconSize + iconGap);
            int y = pendingTop + (index / columns) * (iconSize + iconGap);
            var button = new PendingShopOrderButton(x, y, order, ignored -> {
                if (!order.cancellable() || ClientShopState.cancellationPending(order.orderId())) return;
                UUID requestId = UUID.randomUUID();
                ClientShopState.beginCancellation(order.orderId(), requestId);
                ClientPlayNetworking.send(new CancelShopOrderPayload(view.matchId(), requestId, order.orderId()));
                rebuild();
            });
            button.active = order.cancellable() && !ClientShopState.cancellationPending(order.orderId());
            addRenderableWidget(button);
        }

        int end = Math.min(view.offers().size(), offset + visibleRows);
        for (int index = offset; index < end; index++) {
            var offer = view.offers().get(index);
            ShopItemButton button = new ShopItemButton(contentLeft, productsTop + (index - offset) * ROW_HEIGHT,
                contentWidth, 22, offer.definitionId(), offer.price(), ignored -> {
                    if (ClientShopState.pending(offer.productId()) || ClientGameState.view() == null) return;
                    UUID requestId = UUID.randomUUID();
                    ClientShopState.beginPurchase(offer.productId(), requestId);
                    ClientPlayNetworking.send(new PlaceShopOrderPayload(view.matchId(), requestId, offer.productId(), offer.price()));
                    rebuild();
                });
            button.active = !ClientShopState.pending(offer.productId()) && view.coins() >= offer.price();
            addRenderableWidget(button);
        }

        int footerY = height - 48;
        if (offset > 0) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
            offset = Math.max(0, offset - Math.max(1, visibleRows)); rebuild();
        }).bounds(contentLeft, footerY, contentWidth / 2 - 2, 20).build());
        if (end < view.offers().size()) addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
            offset = Math.min(Math.max(0, view.offers().size() - 1), offset + Math.max(1, visibleRows)); rebuild();
        }).bounds(contentLeft + contentWidth / 2 + 2, footerY, contentWidth / 2 - 2, 20).build());
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(contentLeft, height - 25, contentWidth, 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        int panelWidth = Math.min(400, width - 24);
        int left = (width - panelWidth) / 2;
        graphics.fill(left - 4, 24, left + panelWidth + 4, height - 12, 0xF02A2925);
        graphics.fill(left - 4, 24, left + panelWidth + 4, 47, 0xFF39362F);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 31, 0xFFF2E8D2, false);
        var view = ClientShopState.view();
        if (view == null) {
            var loading = Component.translatable("screen.veiled.shop.loading");
            graphics.text(font, loading, width / 2 - font.width(loading) / 2, 65, 0xFFCEC9BB, false);
        } else {
            var coins = Component.translatable("screen.veiled.shop.balance", view.coins());
            graphics.text(font, coins, width / 2 - font.width(coins) / 2, 53, 0xFFFFD66B, false);
            graphics.text(font, Component.translatable("screen.veiled.shop.pending_title"), left + 4, 72, 0xFFCEC9BB, false);
            int pendingRows = Math.max(1, (view.pendingOrders().size() + Math.max(1, (panelWidth - 16) / 25) - 1)
                / Math.max(1, (panelWidth - 16) / 25));
            int productTop = 88 + pendingRows * 25 + 17;
            graphics.text(font, Component.translatable("screen.veiled.shop.available"), left + 4, productTop - 13, 0xFFCEC9BB, false);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() {
        ClientShopState.cancelOpen();
        minecraft.gui.setScreen(null);
    }
    @Override public boolean isPauseScreen() { return false; }
    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        var view = ClientShopState.view();
        if (view == null || view.offers().isEmpty()) return true;
        offset = Math.max(0, Math.min(Math.max(0, view.offers().size() - visibleRows),
            offset - (int) Math.signum(vertical)));
        rebuild();
        return true;
    }
}
