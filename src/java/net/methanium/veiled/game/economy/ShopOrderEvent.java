package net.methanium.veiled.game.economy;

import java.util.UUID;

public record ShopOrderEvent(UUID buyer, UUID orderId, String definitionId, ShopOrderStatus status, int amount) {}
