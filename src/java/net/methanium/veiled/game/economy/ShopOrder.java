package net.methanium.veiled.game.economy;

import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;

public record ShopOrder(UUID id, UUID buyer, String productId, String definitionId, ItemKind item, int price, int placedDay,
        long sequence, boolean stockReserved, boolean settled) {
    public ShopOrder(UUID id, UUID buyer, ItemKind item, int price, int placedDay,
            long sequence, boolean stockReserved, boolean settled) {
        this(id, buyer, item.name().toLowerCase(java.util.Locale.ROOT), "veiled:" + item.name().toLowerCase(java.util.Locale.ROOT), item, price, placedDay, sequence,
            stockReserved, settled);
    }
    public ShopOrder markSettled() {
        return new ShopOrder(id, buyer, productId, definitionId, item, price, placedDay, sequence, stockReserved, true);
    }
}
