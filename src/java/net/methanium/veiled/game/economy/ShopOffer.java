package net.methanium.veiled.game.economy;

import net.methanium.veiled.game.item.ItemKind;

public record ShopOffer(String productId, ItemKind kind, int displayedPrice) {
    public ShopOffer(ItemKind item, int displayedPrice) {
        this(item.name().toLowerCase(java.util.Locale.ROOT), item, displayedPrice);
    }
    public ItemKind item() { return kind; }
}
