package net.methanium.veiled.game.items.item.model;

import net.methanium.veiled.game.items.item.*;

import java.util.UUID;

public sealed interface DeliveryTarget permits DeliveryTarget.AtPlayer, DeliveryTarget.AtHouse,
        DeliveryTarget.ReservedSlot {
    record AtPlayer(UUID playerId) implements DeliveryTarget {
        public AtPlayer { if (playerId == null) throw new IllegalArgumentException("Missing player"); }
    }

    record AtHouse(UUID playerId) implements DeliveryTarget {
        public AtHouse { if (playerId == null) throw new IllegalArgumentException("Missing player"); }
    }

    record ReservedSlot(UUID playerId, int slot) implements DeliveryTarget {
        public ReservedSlot {
            if (playerId == null || slot < 0) throw new IllegalArgumentException("Invalid reserved slot");
        }
    }
}
