package net.methanium.veiled.game.items.item.transaction;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class ItemCustodyService {
    public record CustodyEntry(UUID playerId, long acquiredTick, long releasedTick) {}

    private final Map<UUID, List<CustodyEntry>> history = new HashMap<>();
    private final Map<UUID, CurrentPossession> current = new HashMap<>();

    PreparedTransfer prepare(List<HolderChange> changes, long tick) {
        Map<UUID, CustodyEntry> released = new HashMap<>();
        Map<UUID, CurrentPossession> acquired = new HashMap<>();
        for (HolderChange change : changes) {
            if (change.previousHolder() != null) {
                CurrentPossession previous = current.get(change.itemId());
                released.put(change.itemId(), new CustodyEntry(previous.playerId(), previous.acquiredTick(), tick));
            }
            if (change.nextHolder() != null) {
                acquired.put(change.itemId(), new CurrentPossession(change.nextHolder(), tick));
            }
        }
        return new PreparedTransfer(released, acquired);
    }

    final class PreparedTransfer {
        private final Map<UUID, CustodyEntry> released;
        private final Map<UUID, CurrentPossession> acquired;

        private PreparedTransfer(Map<UUID, CustodyEntry> released, Map<UUID, CurrentPossession> acquired) {
            this.released = released;
            this.acquired = acquired;
        }

        void apply() {
            released.forEach((id, entry) -> {
                history.computeIfAbsent(id, ignored -> new ArrayList<>()).add(entry);
                current.remove(id);
            });
            current.putAll(acquired);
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
