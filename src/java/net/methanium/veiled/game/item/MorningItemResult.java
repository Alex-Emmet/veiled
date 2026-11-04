package net.methanium.veiled.game.item;

import java.util.List;
import net.methanium.veiled.game.economy.ShopOrder;

public record MorningItemResult(int day, List<MatchItem> deliveries, List<ShopOrder> refunds) {
    public MorningItemResult {
        deliveries = List.copyOf(deliveries);
        refunds = List.copyOf(refunds);
    }
}
