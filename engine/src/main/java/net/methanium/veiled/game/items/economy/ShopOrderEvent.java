package net.methanium.veiled.game.items.economy;

import java.util.UUID;

public record ShopOrderEvent(UUID buyer, UUID orderId, String definitionId, ShopOrderStatus status, int amount) {}
