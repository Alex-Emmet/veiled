package net.methanium.veiled.client.session;

import net.methanium.veiled.client.setup.*;

import net.methanium.veiled.client.*;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;

public final class ClientShopState {
    public enum ShopRequestType { PURCHASE, CANCEL }
    public record PendingShopRequest(UUID requestId, ShopRequestType type, String productId, UUID orderId) {}
    private static ShopViewPayload view;
    private static final Map<UUID, PendingShopRequest> pendingRequests = new HashMap<>();
    private static final Set<UUID> cancellingOrders = new HashSet<>();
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
        if (game == null || ClientAudienceState.observing() || room != null && (room.surface() != net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface.ACTIVE_PARTICIPANT
                || !java.util.Objects.equals(room.matchId(), game.matchId()))) return;
        if (view != null || recoveryFailed()) return;
        if (recoveryRequest != null && ++recoveryTicks < 100) return;
        recoveryRequest = null;
        if (recoveryAttempts >= 3) return;
        recoveryRequest = UUID.randomUUID(); recoveryTicks = 0; recoveryAttempts++;
        net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking.send(
            new net.methanium.veiled.network.payload.gameplay.shop.RequestShopViewPayload(game.matchId(), recoveryRequest));
        net.methanium.veiled.client.diagnostics.ClientUiOpening.requestSent("shop");
    }

    private ClientShopState() {}
    public static ShopViewPayload view() { return view; }
    public static boolean pending(String productId) {
        return pendingRequests.values().stream().anyMatch(request -> request.type() == ShopRequestType.PURCHASE
            && productId.equals(request.productId()));
    }
    public static boolean cancellationPending(UUID orderId) { return cancellingOrders.contains(orderId); }
    public static void beginPurchase(String productId, UUID requestId) {
        pendingRequests.put(requestId, new PendingShopRequest(requestId, ShopRequestType.PURCHASE, productId, null));
    }
    public static void beginCancellation(UUID orderId, UUID requestId) {
        pendingRequests.put(requestId, new PendingShopRequest(requestId, ShopRequestType.CANCEL, null, orderId));
        cancellingOrders.add(orderId);
    }
    public static void completeRequest(UUID requestId) {
        PendingShopRequest request = pendingRequests.remove(requestId);
        if (request != null && request.orderId() != null) cancellingOrders.remove(request.orderId());
    }
    public static boolean update(ShopViewPayload next) {
        if (view != null && !view.matchId().equals(next.matchId())) clear();
        if (view != null && view.matchId().equals(next.matchId()) && next.revision() < revision) return false;
        boolean changed = view == null || view.available() != next.available() || view.coins() != next.coins() || view.day() != next.day()
            || !view.offers().equals(next.offers()) || !view.pendingOrders().equals(next.pendingOrders());
        view = next;
        if (!next.available()) { pendingRequests.clear(); cancellingOrders.clear(); }
        revision = next.revision();
        recoveryRequest = null; recoveryAttempts = 0;
        return changed;
    }
    public static void clear() {
        view = null; revision = -1; pendingRequests.clear(); cancellingOrders.clear();
        recoveryRequest = null; recoveryAttempts = 0; recoveryTicks = 0;
    }
}
