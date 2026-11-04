package net.methanium.veiled.client;

import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.network.payload.gameplay.ShopViewPayload;

public final class ClientShopState {
    private static ShopViewPayload view;
    private static final Map<String, UUID> pending = new java.util.HashMap<>();

    private ClientShopState() {}

    public static ShopViewPayload view() { return view; }
    public static boolean pending(String productId) { return pending.containsKey(productId); }
    public static void begin(String productId, UUID requestId) { pending.put(productId, requestId); }
    public static void reject(UUID requestId) { pending.values().removeIf(requestId::equals); }
    public static void clearPending() { pending.clear(); }
    public static void accept(net.methanium.veiled.network.payload.gameplay.ShopOrderReceiptPayload receipt) {
        pending.values().removeIf(receipt.requestId()::equals);
    }
    public static void update(ShopViewPayload next) { view = next; }
    public static void clear() { view = null; pending.clear(); }
}
