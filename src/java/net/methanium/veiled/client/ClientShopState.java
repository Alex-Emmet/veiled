package net.methanium.veiled.client;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.network.payload.gameplay.ShopViewPayload;

public final class ClientShopState {
    public enum ShopRequestType { PURCHASE, CANCEL }
    public record PendingShopRequest(UUID requestId, ShopRequestType type, String productId, UUID orderId) {}
    private static ShopViewPayload view;
    private static final Map<UUID, PendingShopRequest> pendingRequests = new HashMap<>();
    private static final Set<UUID> cancellingOrders = new HashSet<>();
    private static UUID pendingOpenMatch;
    private static UUID pendingOpenRequest;
    private static long revision = -1;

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
        view = next;
        revision = next.revision();
        return true;
    }
    public static void beginOpen(UUID matchId, UUID requestId) {
        pendingOpenMatch = matchId; pendingOpenRequest = requestId;
    }
    public static boolean consumeOpen(UUID matchId, UUID requestId) {
        boolean matches = requestId != null && matchId.equals(pendingOpenMatch) && requestId.equals(pendingOpenRequest);
        if (matches) cancelOpen();
        return matches;
    }
    public static void cancelOpen() { pendingOpenMatch = null; pendingOpenRequest = null; }
    public static void clear() {
        view = null; revision = -1; pendingRequests.clear(); cancellingOrders.clear(); cancelOpen();
    }
}
