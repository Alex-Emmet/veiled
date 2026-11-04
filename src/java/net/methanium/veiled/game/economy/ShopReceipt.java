package net.methanium.veiled.game.economy;

import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;

public record ShopReceipt(UUID orderId, String productId, ItemKind kind, int chargedCoins, int deliveryDay) {
    public ShopReceipt(UUID orderId, ItemKind kind, int chargedCoins, int deliveryDay) {
        this(orderId, kind.name().toLowerCase(java.util.Locale.ROOT), kind, chargedCoins, deliveryDay);
    }
}
