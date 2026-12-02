package net.methanium.veiled.game.items.economy;

public record ShopPurchaseLimit(int maxPerBuyerPerDay) {
    public ShopPurchaseLimit { if (maxPerBuyerPerDay < 1) throw new IllegalArgumentException("Invalid purchase limit"); }
}
