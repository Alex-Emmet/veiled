package net.methanium.veiled.game.economy;

import java.util.Map;
import java.util.List;
import net.methanium.veiled.game.item.ItemKind;
import net.methanium.veiled.game.item.ItemDefinitionRegistry;

public record EconomyConfig(int startingCoins, int minimumDailyIncome, int initialShopStockMultiplier,
        int maximumPendingOrders, Map<ItemKind, Integer> prices, Map<ItemKind, StockPolicy> stockPolicies,
        Map<String, ShopProduct> products) {
    public EconomyConfig(int startingCoins, int minimumDailyIncome, int initialShopStockMultiplier,
            int maximumPendingOrders, Map<ItemKind, Integer> prices) {
        this(startingCoins, minimumDailyIncome, initialShopStockMultiplier, maximumPendingOrders, prices,
            defaultStockPolicies(prices.keySet(), initialShopStockMultiplier), null);
    }

    public EconomyConfig(int startingCoins, int minimumDailyIncome, int initialShopStockMultiplier,
            int maximumPendingOrders, Map<ItemKind, Integer> prices, Map<ItemKind, StockPolicy> stockPolicies) {
        this(startingCoins, minimumDailyIncome, initialShopStockMultiplier, maximumPendingOrders, prices,
            stockPolicies, null);
    }

    public EconomyConfig {
        if (startingCoins < 0 || minimumDailyIncome < 0 || initialShopStockMultiplier < 1
                || maximumPendingOrders < 1) throw new IllegalArgumentException("Invalid economy configuration");
        prices = Map.copyOf(prices);
        stockPolicies = Map.copyOf(stockPolicies);
        products = products == null ? productsFromLegacy(prices, stockPolicies) : Map.copyOf(products);
        if (!stockPolicies.keySet().containsAll(prices.keySet())) {
            throw new IllegalArgumentException("Every product needs a stock policy");
        }
        if (prices.values().stream().anyMatch(price -> price == null || price < 0)) {
            throw new IllegalArgumentException("Item prices must be non-negative");
        }
        if (products.entrySet().stream().anyMatch(entry -> !entry.getKey().equals(entry.getValue().id())
                || !entry.getValue().definitionId().startsWith("veiled:")
                || entry.getValue().stockPolicy() == null || entry.getValue().offerPolicy() == null)) {
            throw new IllegalArgumentException("Invalid shop product catalog");
        }
        Integer camera = prices.get(ItemKind.CAMERA);
        Integer colorFilm = prices.get(ItemKind.FILM_COLOR);
        if (camera == null || colorFilm == null) {
            throw new IllegalArgumentException("Camera and color film prices are required");
        }
        if ((long) startingCoins + 5L * minimumDailyIncome < (long) camera + colorFilm) {
            throw new IllegalArgumentException("Day-five camera affordability violated");
        }
    }

    private static Map<ItemKind, StockPolicy> defaultStockPolicies(java.util.Set<ItemKind> kinds, int initial) {
        java.util.EnumMap<ItemKind, StockPolicy> policies = new java.util.EnumMap<>(ItemKind.class);
        for (ItemKind kind : kinds) policies.put(kind, new StockPolicy(initial, initial * 4, 1, 2));
        return policies;
    }

    private static Map<String, ShopProduct> productsFromLegacy(Map<ItemKind, Integer> prices,
            Map<ItemKind, StockPolicy> policies) {
        ItemDefinitionRegistry definitions = new ItemDefinitionRegistry();
        var products = new java.util.LinkedHashMap<String, ShopProduct>();
        for (var entry : prices.entrySet()) {
            var definition = definitions.require(entry.getKey());
            String id = definition.shopProductId();
            if (id == null) continue;
            products.put(id, new ShopProduct(id, definition.id(), definition.kind(), entry.getValue(),
                policies.get(entry.getKey()), OfferPolicy.standard()));
        }
        return Map.copyOf(products);
    }

    public static EconomyConfig defaults() {
        var prices = Map.<ItemKind, Integer>ofEntries(
            Map.entry(ItemKind.NOTEBOOK, 25), Map.entry(ItemKind.SEAL, 10),
            Map.entry(ItemKind.DOCUMENT_FOLDER, 45), Map.entry(ItemKind.CAMERA, 350),
            Map.entry(ItemKind.FILM_BW, 30), Map.entry(ItemKind.FILM_COLOR, 40),
            Map.entry(ItemKind.LENS, 65),
            Map.entry(ItemKind.FLASHBULB, 15),
            Map.entry(ItemKind.CROWBAR, 140), Map.entry(ItemKind.LOCKPICK, 75),
            Map.entry(ItemKind.FINGERPRINT_POWDER, 35), Map.entry(ItemKind.LANTERN, 80));
        var policies = defaultStockPolicies(prices.keySet(), 2);
        var products = new java.util.LinkedHashMap<>(productsFromLegacy(prices, policies));
        var lensStock = new StockPolicy(4, 8, 1, 2);
        var lensDefinitions = new ItemDefinitionRegistry();
        for (String definitionId : List.of("veiled:lens_telephoto", "veiled:lens_long")) {
            var definition = lensDefinitions.require(definitionId);
            int price = definitionId.endsWith("telephoto") ? 65 : 100;
            String productId = definitionId;
            products.put(productId, new ShopProduct(productId, definitionId, ItemKind.LENS, price,
                lensStock, OfferPolicy.standard()));
        }
        return new EconomyConfig(20, 75, 2, 8, prices, policies, products);
    }
}
