package net.methanium.veiled.game.items.item;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.game.items.item.transaction.ItemCustodyService;
import net.methanium.veiled.game.session.random.GameRandom;

public final class FingerprintService {
    private final ItemCustodyService custody;
    private final GameRandom random;

    public FingerprintService(ItemCustodyService custody, GameRandom random) {
        this.custody = custody;
        this.random = random;
    }

    public List<UUID> investigate(UUID itemId, long currentTick) {
        var weights = custody.fingerprintWeights(itemId, currentTick);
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
