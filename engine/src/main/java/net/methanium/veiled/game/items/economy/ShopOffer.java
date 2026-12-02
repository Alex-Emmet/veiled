package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.model.ItemKind;

public record ShopOffer(String productId, ItemKind kind, int displayedPrice) {
    public ShopOffer(ItemKind item, int displayedPrice) {
        this(item.name().toLowerCase(java.util.Locale.ROOT), item, displayedPrice);
    }
    public ItemKind item() { return kind; }
}
