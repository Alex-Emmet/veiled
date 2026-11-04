package net.methanium.veiled.game.economy;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.UUID;
import net.methanium.veiled.game.item.ItemKind;

public final class ShopCatalog {
    private final long matchSeed;
    private final Map<String, ShopProduct> products;
    private final Map<Key, List<ShopOffer>> generated = new HashMap<>();

    public ShopCatalog(long matchSeed, Map<ItemKind, Integer> prices) {
        this(matchSeed, prices, OfferPolicy.standard());
    }

    public ShopCatalog(long matchSeed, Map<ItemKind, Integer> prices, OfferPolicy policy) {
        this.matchSeed = matchSeed;
        var definitions = new net.methanium.veiled.game.item.ItemDefinitionRegistry();
        var converted = new java.util.LinkedHashMap<String, ShopProduct>();
        prices.forEach((kind, price) -> {
            var definition = definitions.require(kind);
            String id = definition.shopProductId() == null ? kind.name().toLowerCase(java.util.Locale.ROOT)
                : definition.shopProductId();
            converted.put(id, new ShopProduct(id, definition.id(), kind, price,
                new StockPolicy(0, 0, 0, 0), policy));
        });
        this.products = Map.copyOf(converted);
    }

    public ShopCatalog(long matchSeed, Map<String, ShopProduct> products, boolean productCatalog) {
        this.matchSeed = matchSeed;
        var sorted = new java.util.TreeMap<String, ShopProduct>(products);
        this.products = java.util.Collections.unmodifiableMap(sorted);
    }

    public List<ShopOffer> offers(UUID player, int day) {
        if (player == null || day < 1) throw new IllegalArgumentException("Invalid shop catalog request");
        return generated.computeIfAbsent(new Key(player, day), key -> generate(key.player(), key.day()));
    }

    private List<ShopOffer> generate(UUID player, int day) {
        Map<String, ShopProduct> eligible = new java.util.LinkedHashMap<>();
        products.values().stream().filter(product -> product.offerPolicy().alwaysOffered().contains(product.kind()))
            .forEach(product -> eligible.put(product.id(), product));
        SplittableRandom random = new SplittableRandom(matchSeed ^ player.getMostSignificantBits()
            ^ Long.rotateLeft(player.getLeastSignificantBits(), 17) ^ day * 0x9E3779B97F4A7C15L);
        Map<String, ShopProduct> specialists = new java.util.LinkedHashMap<>();
        products.values().stream().filter(product -> product.offerPolicy().specialistWeights().containsKey(product.kind()))
            .forEach(product -> specialists.put(product.id(), product));
        int count = Math.min(products.values().stream().mapToInt(product -> product.offerPolicy().specialistOfferCount())
            .max().orElse(0), specialists.size());
        for (int index = 0; index < count; index++) {
            int totalWeight = specialists.values().stream().mapToInt(product ->
                product.offerPolicy().specialistWeights().get(product.kind())).sum();
            int choice = random.nextInt(totalWeight);
            String selected = null;
            for (var entry : specialists.entrySet()) {
                choice -= entry.getValue().offerPolicy().specialistWeights().get(entry.getValue().kind());
                if (choice < 0) { selected = entry.getKey(); break; }
            }
            eligible.put(selected, specialists.get(selected));
            specialists.remove(selected);
        }
        return eligible.values().stream().map(product ->
            new ShopOffer(product.id(), product.kind(), product.price())).toList();
    }

    private record Key(UUID player, int day) {}
}
