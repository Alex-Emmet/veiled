package net.methanium.veiled.game.economy;

public record ShopPurchaseLimit(int maxPerBuyerPerDay) {
    public ShopPurchaseLimit { if (maxPerBuyerPerDay < 1) throw new IllegalArgumentException("Invalid purchase limit"); }
}
