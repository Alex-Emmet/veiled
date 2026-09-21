package net.methanium.veiled.game.meeting;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public final class VoteSession {
    private final UUID nominee;
    private final List<UUID> order;

    private final Map<
        UUID,
        VoteIntent
    > lockedIntents =
        new LinkedHashMap<>();

    private int currentIndex;
    private long currentTurnEndTick;

    public VoteSession(
        UUID nominee,
        List<UUID> order
    ) {
        this.nominee = nominee;
        this.order = List.copyOf(order);
    }

    public UUID nominee() {
        return nominee;
    }

    public UUID currentVoter() {
        if (complete()) {
            return null;
        }
        return order.get(currentIndex);
    }

    public boolean complete() {
        return currentIndex
            >= order.size();
    }

    public void lock(
        UUID player,
        VoteIntent vote
    ) {
        lockedIntents.put(
            player,
            vote
        );
    }

    public void advance() {
        currentIndex++;
    }

    public Map<UUID, VoteIntent>
    lockedIntents() {
        return Map.copyOf(
            lockedIntents
        );
    }
}
