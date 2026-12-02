package net.methanium.veiled.game.items.item;

import net.methanium.veiled.game.items.item.transaction.*;

import net.methanium.veiled.game.session.random.*;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.random.GameRandom;

public final class FingerprintService {
    private final ItemCustodyService custody;
    private final GameRandom random;

    public FingerprintService(ItemCustodyService custody, GameRandom random) {
        this.custody = custody;
        this.random = random;
    }

    public List<UUID> investigate(UUID itemId, long currentTick) {
        Map<UUID, Long> weights = new LinkedHashMap<>();
        for (var entry : custody.historyIncludingCurrentHolder(itemId, currentTick)) {
            long duration = Math.max(1, entry.releasedTick() - entry.acquiredTick());
            long age = Math.max(0, currentTick - entry.releasedTick());
            long recency = Math.max(0, 6000 - Math.min(6000, age)) / 12;
            long weight = Math.min(1_000_000_000L, Math.addExact(Math.min(999_999_500L, duration), recency));
            weights.merge(entry.playerId(), weight, Math::max);
        }
        int resultCount = Math.min(3, weights.size());
        List<UUID> result = new ArrayList<>(resultCount);
        while (result.size() < resultCount) {
            long total = weights.values().stream().mapToLong(Long::longValue).sum();
            long draw = random.betweenInclusive(1, total);
            UUID chosen = null;
            for (var entry : weights.entrySet()) {
                draw -= entry.getValue();
                if (draw <= 0) {
                    chosen = entry.getKey();
                    break;
                }
            }
            result.add(chosen);
            weights.remove(chosen);
        }
        return List.copyOf(result);
    }
}
