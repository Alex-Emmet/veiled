package net.methanium.veiled.game.history.role;

import java.util.List;
import java.util.UUID;

public record NightOpeningSeatsRecord(int round, List<UUID> livingInSeatOrder) implements net.methanium.veiled.game.history.HistoryFact {
    public NightOpeningSeatsRecord {
        livingInSeatOrder = List.copyOf(livingInSeatOrder);
    }
}
