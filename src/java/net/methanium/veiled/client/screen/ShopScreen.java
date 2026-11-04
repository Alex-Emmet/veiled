package net.methanium.veiled.client.screen;

import java.util.List;
import net.methanium.veiled.client.ClientGameState;
import net.methanium.veiled.client.ClientShopState;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.network.payload.gameplay.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.RequestShopViewPayload;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;

public final class ShopScreen extends Screen {
    private int offset;
    public ShopScreen() { super(Component.translatable("screen.veiled.shop.title")); }

    @Override protected void init() { rebuild(); }

    public void refresh() { rebuild(); }

    private void rebuild() {
        clearWidgets();
        var view = ClientShopState.view();
        if (view == null) return;
        int left = width / 2 - Math.min(190, width / 2 - 12);
        int rowWidth = Math.min(380, width - 24);
        int y = 80;
        int rows = Math.max(1, (height - 150) / 23);
        int end = Math.min(view.offers().size(), offset + rows);
        for (var offer : view.offers().subList(Math.min(offset, view.offers().size()), end)) {
            String itemKey = "item." + offer.definitionId().replace(':', '.');
            var label = Component.translatable("screen.veiled.shop.buy", Component.translatable(itemKey), offer.price());
            Button button = Button.builder(label, ignored -> {
                if (ClientShopState.pending(offer.productId()) || ClientGameState.view() == null) return;
                var requestId = java.util.UUID.randomUUID();
                ClientShopState.begin(offer.productId(), requestId);
                ClientPlayNetworking.send(new PlaceShopOrderPayload(view.matchId(), requestId, offer.productId()));
                rebuild();
            }).bounds(left, y, rowWidth, 20).build();
            button.active = !ClientShopState.pending(offer.productId()) && view.coins() >= offer.price();
            addRenderableWidget(button);
            y += 23;
        }
        if (offset > 0) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.previous"), ignored -> {
                offset = Math.max(0, offset - rows);
                rebuild();
            }).bounds(left, height - 53, rowWidth / 2 - 2, 20).build());
        }
        if (end < view.offers().size()) {
            addRenderableWidget(Button.builder(Component.translatable("gui.veiled.next"), ignored -> {
                offset = Math.min(view.offers().size() - 1, offset + rows);
                rebuild();
            }).bounds(left + rowWidth / 2 + 2, height - 53, rowWidth / 2 - 2, 20).build());
        }
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(left, height - 28, rowWidth, 20).build());
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0xD0101518);
        graphics.fill(width / 2 - 204, 24, width / 2 + 204, height - 20, 0xF02A2925);
        graphics.fill(width / 2 - 204, 24, width / 2 + 204, 47, 0xFF39362F);
        graphics.text(font, title, width / 2 - font.width(title) / 2, 31, 0xFFF2E8D2, false);
        var view = ClientShopState.view();
        if (view != null) {
            var coins = Component.translatable("screen.veiled.shop.balance", view.coins());
            graphics.text(font, coins, width / 2 - font.width(coins) / 2, 51, 0xFFFFD66B, false);
            List<String> pending = view.pendingOrders();
            int y = height - 76;
            for (String order : pending.stream().limit(2).toList()) {
                graphics.text(font, Component.translatable("screen.veiled.shop.pending", order), width / 2 - 190,
                    y, 0xFFCEC9BB, false);
                y -= font.lineHeight + 1;
            }
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
    }

    @Override public void onClose() { minecraft.gui.setScreen(null); }
    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        var view = ClientShopState.view();
        if (view == null || view.offers().isEmpty()) return true;
        int rows = Math.max(1, (height - 150) / 23);
        offset = Math.max(0, Math.min(view.offers().size() - rows, offset - (int) Math.signum(vertical)));
        rebuild();
        return true;
    }
}
