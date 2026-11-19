package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.List;
import net.methanium.veiled.game.items.economy.ShopOrder;

public record MorningItemResult(int day, List<MatchItem> deliveries, List<ShopOrder> refunds) {
    public MorningItemResult {
        deliveries = List.copyOf(deliveries);
        refunds = List.copyOf(refunds);
    }
}
