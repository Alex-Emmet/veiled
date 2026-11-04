package net.methanium.veiled.game.economy;

import java.util.Objects;
import net.methanium.veiled.game.item.ItemKind;

public record ShopProduct(String id, String definitionId, ItemKind kind, int price,
        StockPolicy stockPolicy, OfferPolicy offerPolicy) {
    public ShopProduct {
        if (id == null || id.isBlank() || definitionId == null || definitionId.isBlank()
                || kind == null || price < 0) throw new IllegalArgumentException("Invalid shop product");
        Objects.requireNonNull(stockPolicy);
        Objects.requireNonNull(offerPolicy);
        if (new net.methanium.veiled.game.item.ItemDefinitionRegistry().require(definitionId).kind() != kind) {
            throw new IllegalArgumentException("Shop product definition does not match its kind");
        }
    }
}
