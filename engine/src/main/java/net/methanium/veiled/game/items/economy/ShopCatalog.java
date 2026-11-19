package net.methanium.veiled.game.items.economy;

import net.methanium.veiled.game.session.random.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.SplittableRandom;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.ToIntFunction;
import java.util.stream.Collectors;
import net.methanium.veiled.game.session.random.RandomDomain;
import net.methanium.veiled.game.items.item.model.ItemKind;

public final class ShopCatalog {
    private final long matchSeed;
    private final Map<String, ShopProduct> products;
    private final ShopCatalogPolicy policy;
    private final Map<Key, List<ShopOffer>> generated = new HashMap<>();

    public ShopCatalog(long matchSeed, Map<String, ShopProduct> products, ShopCatalogPolicy policy) {
        this.matchSeed = matchSeed;
        this.products = Map.copyOf(new TreeMap<>(products));
        this.policy = policy;
        for (ShopProduct product : products.values()) {
            if (!product.alwaysOffered() && !policy.groupWeights().containsKey(product.offerGroup())) {
                throw new IllegalArgumentException("Missing offer group weight: " + product.offerGroup());
            }
        }
    }

    public List<ShopOffer> offers(UUID player, int day) {
        if (player == null || day < 0) throw new IllegalArgumentException("Invalid shop catalog request");
        return generated.computeIfAbsent(new Key(player, day), key -> generate(key.player(), key.day()));
    }

    private List<ShopOffer> generate(UUID player, int day) {
        var selected = new LinkedHashMap<String, ShopProduct>();
        products.values().stream().filter(ShopProduct::alwaysOffered)
            .sorted(Comparator.comparing(ShopProduct::id)).forEach(product -> selected.put(product.id(), product));
        var groups = products.values().stream().filter(product -> !product.alwaysOffered())
            .collect(Collectors.groupingBy(ShopProduct::offerGroup, TreeMap::new, Collectors.toCollection(ArrayList::new)));
        long seed = RandomDomain.ECONOMY.seed(matchSeed ^ player.getMostSignificantBits()
            ^ Long.rotateLeft(player.getLeastSignificantBits(), 17) ^ (0x9E3779B97F4A7C15L * day));
        var random = new SplittableRandom(seed);
        int count = Math.min(policy.specialistGroupCount(), groups.size());
        for (int index = 0; index < count; index++) {
            List<String> groupIds = new ArrayList<>(groups.keySet());
            String group = weightedPick(groupIds, policy.groupWeights()::get, random);
            List<ShopProduct> variants = groups.remove(group).stream()
                .sorted(Comparator.comparing(ShopProduct::id)).toList();
            ShopProduct product = weightedPick(variants, ShopProduct::variantWeight, random);
            selected.put(product.id(), product);
        }
        return selected.values().stream().map(product -> new ShopOffer(product.id(), product.kind(),
            product.pricePolicy().price(matchSeed, product.id(), day))).toList();
    }

    private static <T> T weightedPick(List<T> candidates, ToIntFunction<T> weight, SplittableRandom random) {
        int total = 0;
        for (T candidate : candidates) {
            int value = weight.applyAsInt(candidate);
            if (value < 1) throw new IllegalArgumentException("Invalid weight");
            total = Math.addExact(total, value);
        }
        int draw = random.nextInt(total);
        for (T candidate : candidates) {
            draw -= weight.applyAsInt(candidate);
            if (draw < 0) return candidate;
        }
        throw new IllegalStateException("Weighted selection failed");
    }

    private record Key(UUID player, int day) {}
}
