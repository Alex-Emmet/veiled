package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.*;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.Objects;

public final class ItemCustodyService {
    public record CustodyEntry(UUID playerId, long acquiredTick, long releasedTick) {}

    private final Map<UUID, List<CustodyEntry>> history = new HashMap<>();
    private final Map<UUID, CurrentPossession> current = new HashMap<>();

    void created(UUID itemId, UUID holder, long tick) {
        if (holder != null) current.put(itemId, new CurrentPossession(holder, tick));
    }

    void transferred(UUID itemId, UUID nextHolder, long tick) {
        CurrentPossession previous = current.remove(itemId);
        if (previous != null && !previous.playerId().equals(nextHolder)) {
            history.computeIfAbsent(itemId, ignored -> new ArrayList<>())
                .add(new CustodyEntry(previous.playerId(), previous.acquiredTick(), tick));
        } else if (previous != null) {
            current.put(itemId, previous);
            return;
        }
        if (nextHolder != null) current.put(itemId, new CurrentPossession(nextHolder, tick));
    }

    void transferredAll(Map<UUID, UUID> nextHolders, long tick) {
        for (Map.Entry<UUID, UUID> entry : nextHolders.entrySet()) {
            UUID itemId = entry.getKey();
            UUID nextHolder = entry.getValue();
            CurrentPossession previous = current.get(itemId);
            if (previous != null && Objects.equals(previous.playerId(), nextHolder)) continue;
            if (previous != null) {
                history.computeIfAbsent(itemId, ignored -> new ArrayList<>())
                    .add(new CustodyEntry(previous.playerId(), previous.acquiredTick(), tick));
            }
            current.remove(itemId);
            if (nextHolder != null) current.put(itemId, new CurrentPossession(nextHolder, tick));
        }
    }

    public List<CustodyEntry> history(UUID itemId) {
        return List.copyOf(history.getOrDefault(itemId, List.of()));
    }

    public List<CustodyEntry> historyIncludingCurrentHolder(UUID itemId, long currentTick) {
        List<CustodyEntry> result = new ArrayList<>(history(itemId));
        CurrentPossession possession = current.get(itemId);
        if (possession != null) {
            result.add(new CustodyEntry(possession.playerId(), possession.acquiredTick(), currentTick));
        }
        return List.copyOf(result);
    }

    private record CurrentPossession(UUID playerId, long acquiredTick) {}
}
