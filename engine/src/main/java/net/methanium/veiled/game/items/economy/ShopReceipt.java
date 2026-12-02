package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.items.item.model.*;

import java.util.UUID;
import net.methanium.veiled.game.items.item.model.ItemKind;

public record ShopReceipt(UUID orderId, String productId, String definitionId, ItemKind kind,
        int chargedCoins, int deliveryDay, int balance, ShopOrderStatus status) {}
