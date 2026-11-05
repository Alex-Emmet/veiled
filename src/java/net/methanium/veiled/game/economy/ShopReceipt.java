package net.methanium.veiled.game.economy;

import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;

public record ShopReceipt(UUID orderId, String productId, String definitionId, ItemKind kind,
        int chargedCoins, int deliveryDay, int balance, ShopOrderStatus status) {}
