package net.methanium.veiled.client.screen;

import java.util.UUID;
import net.methanium.veiled.client.diagnostics.ClientUiOpening;
import net.methanium.veiled.client.network.ClientItemRequestIds;
import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.client.onboarding.OnboardingExposure;
import net.methanium.veiled.client.screen.book.render.RoleBookRenderer;
import net.methanium.veiled.client.screen.setup.room.BookUi;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientShopState;
import net.methanium.veiled.item.VeiledItems;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.gameplay.shop.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload.Offer;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload.Order;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.renderer.RenderPipelines;
import net.minecraft.network.chat.Component;
import net.minecraft.resources.Identifier;
import net.minecraft.world.item.ItemStack;
import net.minecraft.world.item.Items;

public final class ShopScreen extends Screen {
    private static final Identifier PLANKS = Identifier.withDefaultNamespace("textures/block/dark_oak_planks.png");
    private static final int GOLD = 0xFFFFDA78, CREAM = 0xFFFFF2D6;
    private final RoleBookRenderer paper = new RoleBookRenderer();
    private int left, top, receipt, columns, page, orderPage;
    private Offer selected;
    private boolean recoveryFailed;

    public ShopScreen() { super(Component.translatable("screen.veiled.shop.title")); }

    @Override protected void init() {
        columns = width >= 364 ? 4 : 3;
        left = (width - (196 + columns * 40)) / 2;
        top = (height - 200) / 2;
        receipt = left + columns * 40 + 25;
        refresh();
    }

    @Override public void tick() {
        if (recoveryFailed != ClientShopState.recoveryFailed()) refresh();
    }

    public void refresh() {
        clearWidgets();
        recoveryFailed = ClientShopState.recoveryFailed();
        if (recoveryFailed) addRenderableWidget(Button.builder(Component.translatable("screen.veiled.setup.retry"), ignored -> {
            ClientShopState.retryRecovery();
            refresh();
        }).bounds(width / 2 - 60, top + 110, 120, 20).build());
        var view = ClientShopState.view();
        if (view == null || !view.available()) return;

        int capacity = columns * 3;
        int pages = Math.ceilDiv(view.offers().size(), capacity);
        page = Math.clamp(page, 0, Math.max(0, pages - 1));
        var offers = view.offers().subList(page * capacity, Math.min(view.offers().size(), (page + 1) * capacity));
        selected = offers.stream().filter(o -> selected != null && o.productId().equals(selected.productId()))
            .findFirst().orElse(offers.isEmpty() ? null : offers.getFirst());
        for (int i = 0; i < offers.size(); i++) {
            var offer = offers.get(i);
            addRenderableWidget(new ShopItemButton(left + 16 + i % columns * 40, top + 39 + i / columns * 42,
                offer, offer == selected, view.coins() >= offer.price(), ignored -> {
                    selected = offer;
                    refresh();
                }));
        }
        if (pages > 1) {
            arrow(left + 14, top + 170, -1, false, page > 0);
            arrow(receipt - 34, top + 170, 1, false, page + 1 < pages);
        }
        if (selected != null) {
            var offer = selected;
            boolean retry = ClientShopState.purchaseUnresolved(offer.productId());
            var label = retry ? Component.translatable("screen.veiled.setup.retry")
                : Component.translatable("screen.veiled.shop.buy", offer.price());
            var buy = addRenderableWidget(Button.builder(label, ignored -> buy(view, offer))
                .bounds(receipt + 11, top + 85, 135, 20).build());
            buy.active = retry || view.mutationsAllowed() && !ClientShopState.pending(offer.productId()) && view.coins() >= offer.price();
            String id = offer.definitionId();
            buy.setTooltip(Tooltip.create(Component.translatable("tooltip.veiled.shop." + id.substring(id.indexOf(':') + 1))));
        }

        int orders = view.pendingOrders().size();
        orderPage = Math.clamp(orderPage, 0, Math.max(0, orders - 1));
        if (orders == 0) return;
        var order = view.pendingOrders().get(orderPage);
        boolean retry = ClientShopState.cancellationUnresolved(order.orderId());
        if (retry || view.mutationsAllowed() && order.cancellable() && !ClientShopState.cancellationPending(order.orderId()))
            addRenderableWidget(new PendingShopOrderButton(receipt + 128, top + 134, order, retry, ignored -> cancel(view, order)));
        if (orders > 1) {
            arrow(receipt + 10, top + 159, -1, true, orderPage > 0);
            arrow(receipt + 127, top + 159, 1, true, orderPage + 1 < orders);
        }
    }

    private void arrow(int x, int y, int step, boolean orders, boolean enabled) {
        var label = Component.literal(step < 0 ? "<" : ">");
        addRenderableWidget(new Button(x, y, 20, 20, label, ignored -> {
            if (orders) orderPage += step;
            else page += step;
            refresh();
        }, narration -> narration.get()) {
            @Override public void extractContents(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
                int color = orders ? BookUi.INK : CREAM;
                if (!active) color = orders ? BookUi.FADE : 0xFFAB916F;
                else if (isHoveredOrFocused()) color = orders ? BookUi.RED : GOLD;
                graphics.text(font, label, x + 7, y + 6, color, false);
            }
        }).active = enabled;
    }

    private void buy(ShopViewPayload view, Offer offer) {
        if (ClientShopState.retryPurchase(offer.productId())) { refresh(); return; }
        if (!view.mutationsAllowed() || ClientShopState.pending(offer.productId()) || ClientGameState.view() == null) return;
        UUID requestId = ClientItemRequestIds.create();
        var request = new PlaceShopOrderPayload(view.matchId(), requestId, offer.productId(), offer.price());
        if (ClientParticipantRequests.send(Family.SHOP_PURCHASE, view.matchId(), requestId, request, ClientShopState::unresolved).submitted())
            ClientShopState.beginPurchase(request);
        refresh();
    }

    private void cancel(ShopViewPayload view, Order order) {
        if (ClientShopState.retryCancellation(order.orderId())) { refresh(); return; }
        if (!view.mutationsAllowed() || !order.cancellable() || ClientShopState.cancellationPending(order.orderId())) return;
        UUID requestId = ClientItemRequestIds.create();
        var request = new CancelShopOrderPayload(view.matchId(), requestId, order.orderId());
        if (ClientParticipantRequests.send(Family.SHOP_CANCEL, view.matchId(), requestId, request, ClientShopState::unresolved).submitted())
            ClientShopState.beginCancellation(request);
        refresh();
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        graphics.fill(0, 0, width, height, 0x90101518);
        int right = receipt + 171;
        graphics.fill(left - 2, top - 2, right + 2, top + 203, 0xFF100C09);
        graphics.enableScissor(left, top, right, top + 200);
        for (int y = top; y < top + 200; y += 64)
            for (int x = left; x < right; x += 64)
                graphics.blit(RenderPipelines.GUI_TEXTURED, PLANKS, x, y, 0, 0, 64, 64, 16, 16, 16, 16, 0xFFFFFFFF);
        graphics.disableScissor();
        graphics.fill(left, top, right, top + 1, 0xFF986035);
        graphics.fill(left, top, left + 1, top + 200, 0xFF815339);
        ClientUiOpening.background(this, "custom");
        var view = ClientShopState.view();
        if (view == null || !view.available()) {
            graphics.text(font, title, left + 16, top + 18, CREAM, false);
            var loading = Component.translatable(view == null ? "screen.veiled.shop.loading" : "screen.veiled.shop.result.shop_unavailable");
            graphics.centeredText(font, loading, width / 2, top + 85, CREAM);
        } else {
            OnboardingExposure.shopVisible();
            var balance = Component.translatable("screen.veiled.shop.balance", view.coins());
            int x = receipt - 14 - font.width(balance);
            boolean stacked = left + 16 + font.width(title) + 20 > x;
            graphics.text(font, title, left + 16, top + (stacked ? 9 : 18), CREAM, false);
            int balanceY = top + (stacked ? 23 : 18);
            graphics.item(new ItemStack(Items.GOLD_NUGGET), x - 18, balanceY - 5);
            graphics.text(font, balance, x, balanceY, GOLD, false);
            int pages = Math.ceilDiv(view.offers().size(), columns * 3);
            if (pages > 1) graphics.centeredText(font, (page + 1) + " / " + pages, (left + receipt) / 2, top + 176, CREAM);
            drawReceipt(graphics, view);
            ClientUiOpening.content(this);
        }
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (children().stream().anyMatch(child -> child instanceof PendingShopOrderButton button && button.isHoveredOrFocused()))
            OnboardingExposure.shopCancellationVisible();
    }

    private void drawReceipt(GuiGraphicsExtractor graphics, ShopViewPayload view) {
        int x = receipt + 12;
        graphics.fill(receipt + 2, top + 14, receipt + 159, top + 189, 0x8024180F);
        paper.extractPaper(graphics, new UiRect(receipt, top + 12, receipt + 157, top + 185));
        for (int i = 0; i < 156; i += 6)
            graphics.fill(receipt + i + 3, top + 185, receipt + i + 6, top + 187, BookUi.PAPER);
        for (int i = 0; i < 140; i += 5)
            graphics.fill(receipt + 8 + i, top + 111, receipt + 11 + i, top + 112, BookUi.RULE);

        if (selected != null) {
            String id = selected.definitionId();
            graphics.pose().pushMatrix();
            graphics.pose().translate(x - 2, top + 19);
            graphics.pose().scale(2);
            graphics.item(new ItemStack(VeiledItems.get(id)), 0, 0);
            graphics.pose().popMatrix();
            var name = Component.translatable("item." + id.replace(':', '.'));
            var lines = font.split(name, 95);
            for (int i = 0; i < Math.min(2, lines.size()); i++)
                graphics.text(font, lines.get(i), x + 39, top + (lines.size() > 1 ? 18 : 26) + i * font.lineHeight, BookUi.INK, false);
            graphics.text(font, Component.translatable("screen.veiled.shop.balance", selected.price()), x + 39, top + 39, BookUi.FADE, false);
            var description = Component.translatable("tooltip.veiled.shop." + id.substring(id.indexOf(':') + 1));
            int y = top + 54;
            for (var line : font.split(description, 135)) {
                if (y >= top + 81) break;
                graphics.text(font, line, x, y, BookUi.INK, false);
                y += font.lineHeight;
            }
        }

        graphics.text(font, Component.translatable("screen.veiled.shop.pending_title"), x, top + 121, BookUi.INK, false);
        int count = view.pendingOrders().size();
        if (count == 0) return;
        var order = view.pendingOrders().get(orderPage);
        graphics.item(new ItemStack(VeiledItems.get(order.definitionId())), x - 2, top + 137);
        var name = Component.translatable("item." + order.definitionId().replace(':', '.'));
        graphics.text(font, font.plainSubstrByWidth(name.getString(), 94), x + 19, top + 137, BookUi.INK, false);
        graphics.text(font, Component.translatable("screen.veiled.shop.delivery_day", order.deliveryDay()), x + 19, top + 149, BookUi.FADE, false);
        if (count > 1) {
            String position = (orderPage + 1) + " / " + count;
            graphics.text(font, position, receipt + 78 - font.width(position) / 2, top + 165, BookUi.INK, false);
        }
        OnboardingExposure.participantTopic(this, "shop.delivery", java.util.List.of(order.orderId()));
    }

    @Override public boolean isPauseScreen() { return false; }

    @Override public boolean mouseScrolled(double mouseX, double mouseY, double horizontal, double vertical) {
        if (mouseX >= receipt && mouseY >= top + 111) orderPage -= (int) Math.signum(vertical);
        else page -= (int) Math.signum(vertical);
        refresh();
        return true;
    }
}
