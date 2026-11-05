package net.methanium.veiled.game.economy;

import java.util.Objects;
import net.methanium.veiled.game.item.ItemDefinitionRegistry;
import net.methanium.veiled.game.item.ItemKind;

public record ShopProduct(String id, String definitionId, ItemKind kind, ShopPricePolicy pricePolicy,
        StockPolicy stockPolicy, String offerGroup, boolean alwaysOffered, int variantWeight,
        int maxPerBuyerPerDay) {
    public ShopProduct {
        if (id == null || id.isBlank() || definitionId == null || definitionId.isBlank()
                || kind == null || offerGroup == null || offerGroup.isBlank()
                || variantWeight < 1 || maxPerBuyerPerDay < 1) {
            throw new IllegalArgumentException("Invalid shop product");
        }
        Objects.requireNonNull(pricePolicy);
        Objects.requireNonNull(stockPolicy);
        if (new ItemDefinitionRegistry().require(definitionId).kind() != kind) {
            throw new IllegalArgumentException("Shop product definition does not match its kind");
        }
    }
}
