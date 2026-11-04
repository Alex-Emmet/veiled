package net.methanium.veiled.game.history;

import java.util.List;
import java.util.UUID;

public record NightOpeningSeatsRecord(int round, List<UUID> livingInSeatOrder) {
    public NightOpeningSeatsRecord {
        livingInSeatOrder = List.copyOf(livingInSeatOrder);
    }
}
