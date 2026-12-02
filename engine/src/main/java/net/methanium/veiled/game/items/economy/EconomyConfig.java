package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.model.ItemKind;

public record EconomyConfig(int startingCoins, IncomePolicy income, ShopCatalogPolicy catalog,
        int maximumPendingOrders, Map<String, ShopProduct> products) {
    private static final String INSTANT_DEVELOPER = "instant_developer";

    public EconomyConfig {
        if (startingCoins < 0 || maximumPendingOrders < 1) throw new IllegalArgumentException("Invalid economy configuration");
        Objects.requireNonNull(income);
        Objects.requireNonNull(catalog);
        products = Map.copyOf(products);
        if (products.isEmpty()) throw new IllegalArgumentException("Shop catalog cannot be empty");
        ItemDefinitionRegistry definitions = ItemDefinitionRegistry.standard();
        for (var entry : products.entrySet()) {
            ShopProduct product = entry.getValue();
            if (!entry.getKey().equals(product.id())) throw new IllegalArgumentException("Shop product ID mismatch");
            if (definitions.require(product.definitionId()).scope()
                    != net.methanium.veiled.game.items.item.definitions.ItemUsageScope.MATCH_ITEM)
                throw new IllegalArgumentException("Reference tools cannot be shop products");
            if (!product.alwaysOffered() && !catalog.groupWeights().containsKey(product.offerGroup())) {
                throw new IllegalArgumentException("Missing offer group weight: " + product.offerGroup());
            }
        }
    }

    public static EconomyConfig defaults() {
        var definitions = ItemDefinitionRegistry.standard();
        var products = new LinkedHashMap<String, ShopProduct>();
        var prices = Map.ofEntries(
            Map.entry("door_wedge", 50), Map.entry("public_bug", 70), Map.entry("private_bug", 100),
            Map.entry("wavewatcher", 90), Map.entry("tape_recorder", 120),
            Map.entry("notebook", 25), Map.entry("seal", 10), Map.entry("document_folder", 45),
            Map.entry("camera", 350), Map.entry("camera_case", 120), Map.entry("film_bw", 30),
            Map.entry("film_color", 40), Map.entry("flashbulb", 15), Map.entry("crowbar", 140),
            Map.entry("lockpick", 75), Map.entry("fingerprint_powder", 35), Map.entry("lantern", 80),
            Map.entry("telephoto", 65), Map.entry("long", 100), Map.entry(INSTANT_DEVELOPER, 35));
        var common = new StockPolicy(2, 0, 5, 8, 1, 3, 1);
        var consumable = new StockPolicy(3, 1, 5, 12, 2, 5, 1);
        var limited = new StockPolicy(1, 1, 5, 4, 0, 1, 3);
        var rare = new StockPolicy(1, 0, 5, 2, 0, 1, 4);
        for (var entry : prices.entrySet()) {
            String id = entry.getKey();
            String definitionId = switch (id) {
                case "telephoto" -> "veiled:lens_telephoto";
                case "long" -> "veiled:lens_long";
                default -> "veiled:" + id;
            };
            ItemKind kind = definitions.require(definitionId).kind();
            String group = switch (id) {
                case "notebook", "seal", "document_folder" -> "documents";
                case "camera", "film_bw", "film_color", INSTANT_DEVELOPER -> "photography";
                case "telephoto", "long" -> "lenses";
                case "camera_case" -> "camera_accessories";
                case "crowbar", "lockpick", "door_wedge" -> "tools";
                case "lantern" -> "lighting";
                default -> "investigation";
            };
            boolean always = group.equals("documents") || group.equals("photography");
            StockPolicy stock = switch (id) {
                case "camera", "camera_case", "lantern" -> limited;
                case "telephoto", "long", "crowbar", "lockpick" -> rare;
                case "film_bw", "film_color", "flashbulb", "fingerprint_powder", INSTANT_DEVELOPER -> consumable;
                default -> common;
            };
            ShopPricePolicy price = id.equals("camera")
                ? new ShopPricePolicy.DailyRange(350, -40, 40, 10)
                : new ShopPricePolicy.Fixed(entry.getValue());
            products.put(id, new ShopProduct(id, definitionId, kind, price, stock, group, always, 1, 1));
        }
        return new EconomyConfig(500, IncomePolicy.standard(10), new ShopCatalogPolicy(3, Map.of(
            "lenses", 1, "camera_accessories", 1, "tools", 1, "investigation", 1, "lighting", 1)),
            8, products);
    }

    public EconomyConfig withDefaultDevices() {
        var defaultProducts = defaults().products();
        var previousDefaults = new LinkedHashMap<>(defaultProducts);
        if (!products.containsKey(INSTANT_DEVELOPER)) previousDefaults.remove(INSTANT_DEVELOPER);

        previousDefaults.values().removeIf(product -> switch (product.kind()) {
            case DOOR_WEDGE, PUBLIC_BUG, PRIVATE_BUG, WAVEWATCHER, TAPE_RECORDER -> true;
            default -> false;
        });
        if (!products.equals(previousDefaults)) return this;

        return new EconomyConfig(startingCoins, income, catalog, maximumPendingOrders, defaultProducts);
    }

    public EconomyConfig withCurrentDefaultProducts() {
        if (products.containsKey(INSTANT_DEVELOPER)) return this;

        var defaultProducts = defaults().products();
        if (products.size() != defaultProducts.size() - 1
                || !defaultProducts.entrySet().containsAll(products.entrySet())) return this;

        return new EconomyConfig(startingCoins, income, catalog, maximumPendingOrders, defaultProducts);
    }
}
