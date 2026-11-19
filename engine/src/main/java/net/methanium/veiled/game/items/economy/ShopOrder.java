package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.items.item.model.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;

public record ShopOrder(UUID id, UUID requestId, UUID buyer, String productId, String definitionId,
        ItemKind item, int price, int placedDay, long sequence, boolean stockReserved, ShopOrderStatus status) {
    public ShopOrder withStatus(ShopOrderStatus next) {
        return new ShopOrder(id, requestId, buyer, productId, definitionId, item, price, placedDay,
            sequence, stockReserved, next);
    }
    public boolean cancellable() { return status == ShopOrderStatus.PENDING; }
}
