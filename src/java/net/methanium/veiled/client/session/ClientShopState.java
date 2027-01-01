package net.methanium.veiled.client.session;

import net.methanium.veiled.client.network.ClientParticipantRequests;
import net.methanium.veiled.network.payload.gameplay.feedback.RequestDeferredPayload.Family;
import net.methanium.veiled.network.payload.gameplay.shop.CancelShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.PlaceShopOrderPayload;
import net.methanium.veiled.network.payload.gameplay.shop.RequestShopViewPayload;
import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;

public final class ClientShopState {
    private record Notification(UUID matchId, UUID orderId, String status) {}

    private static ShopViewPayload view;
    private static final Map<UUID, PlaceShopOrderPayload> purchases = new HashMap<>();
    private static final Map<UUID, CancelShopOrderPayload> cancellations = new HashMap<>();
    private static final Set<Notification> notifications = new HashSet<>();
    private static long revision = -1;
    private static UUID recoveryRequest;
    private static int recoveryTicks, recoveryAttempts;
    public static boolean recoveryFailed() { return recoveryAttempts >= 3 && recoveryRequest == null && view == null; }
    public static void retryRecovery() { if (recoveryRequest == null) recoveryAttempts = 0; }
    public static void tick(net.minecraft.client.Minecraft client) {
        var connection = client.getConnection();
        if (client.level == null || connection == null
                || !ClientRoomSession.owns(ClientRoomSession.token(), connection.getConnection())) return;
        var game = ClientGameState.view();
        var room = ClientRoomState.view();
        if (game == null || !ClientMatchLifecycleState.inMatch(game.matchId()) || ClientAudienceState.observing()
                || room != null && (room.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                || !java.util.Objects.equals(room.matchId(), game.matchId()))) return;
        if (view != null || recoveryFailed()) return;
        if (recoveryRequest != null && ++recoveryTicks < 100) return;
        recoveryRequest = null;
        if (recoveryAttempts >= 3) return;
        var request = UUID.randomUUID();
        if (!ClientParticipantRequests.send(Family.SHOP_READ, game.matchId(), request,
                new RequestShopViewPayload(game.matchId(), request)).submitted()) return;
        recoveryRequest = request; recoveryTicks = 0; recoveryAttempts++;
        net.methanium.veiled.client.diagnostics.ClientUiOpening.requestSent("shop");
    }

    private ClientShopState() {}
    public static ShopViewPayload view() { return view; }
    public static PlaceShopOrderPayload pendingPurchase(String productId) {
        return purchases.values().stream().filter(payload -> productId.equals(payload.productId())).findFirst().orElse(null);
    }

    private static CancelShopOrderPayload pendingCancellation(UUID orderId) {
        return cancellations.values().stream().filter(payload -> orderId.equals(payload.orderId())).findFirst().orElse(null);
    }

    public static boolean pending(String productId) { return pendingPurchase(productId) != null; }
    public static boolean cancellationPending(UUID orderId) { return pendingCancellation(orderId) != null; }

    public static boolean purchaseUnresolved(String productId) {
        var payload = pendingPurchase(productId);
        return payload != null && ClientParticipantRequests.unresolved(Family.SHOP_PURCHASE, payload.matchId(), payload.requestId());
    }

    public static boolean cancellationUnresolved(UUID orderId) {
        var payload = pendingCancellation(orderId);
        return payload != null && ClientParticipantRequests.unresolved(Family.SHOP_CANCEL, payload.matchId(), payload.requestId());
    }

    public static boolean retryPurchase(String productId) {
        var payload = pendingPurchase(productId);
        return payload != null && ClientParticipantRequests.retryUnresolved(Family.SHOP_PURCHASE, payload.matchId(), payload.requestId());
    }

    public static boolean retryCancellation(UUID orderId) {
        var payload = pendingCancellation(orderId);
        return payload != null && ClientParticipantRequests.retryUnresolved(Family.SHOP_CANCEL, payload.matchId(), payload.requestId());
    }

    public static void unresolved() {
        var client = net.minecraft.client.Minecraft.getInstance();
        net.methanium.veiled.client.hud.ClientUiState.showPopup(
            net.minecraft.network.chat.Component.translatable("screen.veiled.shop.result.unresolved"), 100);
        if (client.gui.screen() instanceof net.methanium.veiled.client.screen.ShopScreen screen) screen.refresh();
    }

    public static void beginPurchase(PlaceShopOrderPayload request) { purchases.put(request.requestId(), request); }
    public static void beginCancellation(CancelShopOrderPayload request) { cancellations.put(request.requestId(), request); }

    public static void completeRequest(UUID requestId) {
        purchases.remove(requestId);
        cancellations.remove(requestId);
    }

    public static boolean receiveNotification(UUID matchId, UUID orderId, String status) {
        return notifications.add(new Notification(matchId, orderId, status));
    }

    public static boolean update(ShopViewPayload next) {
        if (view != null && !view.matchId().equals(next.matchId())) clear();
        if (view != null && view.matchId().equals(next.matchId()) && next.revision() < revision) return false;
        boolean changed = view == null || view.available() != next.available() || view.coins() != next.coins() || view.day() != next.day()
            || view.mutationsAllowed() != next.mutationsAllowed()
            || !view.offers().equals(next.offers()) || !view.pendingOrders().equals(next.pendingOrders());
        view = next;
        revision = next.revision();
        recoveryRequest = null; recoveryAttempts = 0;
        return changed;
    }
    public static void clear() {
        view = null; revision = -1; purchases.clear(); cancellations.clear();
        notifications.clear();
        recoveryRequest = null; recoveryAttempts = 0; recoveryTicks = 0;
    }
}
