package net.methanium.veiled.game.items.economy;

import java.util.Map;

public record ShopCatalogPolicy(int specialistGroupCount, Map<String, Integer> groupWeights) {
    public ShopCatalogPolicy {
        groupWeights = Map.copyOf(groupWeights);
        if (specialistGroupCount < 0 || groupWeights.entrySet().stream()
                .anyMatch(entry -> entry.getKey() == null || entry.getKey().isBlank()
                    || entry.getValue() == null || entry.getValue() < 1)
                || groupWeights.values().stream().mapToLong(Integer::longValue).sum() > Integer.MAX_VALUE) {
            throw new IllegalArgumentException("Invalid shop catalog policy");
        }
    }
}
