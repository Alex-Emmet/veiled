package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.definitions.*;
import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.items.item.*;

import java.util.Map;
import java.util.UUID;

final class ItemReferenceTransitionPolicy {
    private ItemReferenceTransitionPolicy() {}

    static void validateReferenceTransitions(ItemDefinitionRegistry definitions, Map<UUID, MatchItem> before,
            Map<UUID, MatchItem> after) {
        for (var next : after.values()) {
            var previous = before.get(next.id());
            boolean reference = definitions.require(next.definitionId()).scope() == ItemUsageScope.OBSERVER_REFERENCE;
            boolean wasReference = previous != null
                && definitions.require(previous.definitionId()).scope() == ItemUsageScope.OBSERVER_REFERENCE;
            if (!reference && !wasReference) continue;
            if (previous == null) {
                if (!(next.location() instanceof ItemLocation.Held)) throw new IllegalArgumentException("Reference must be issued to a holder");
                continue;
            }
            if (!reference || !wasReference || !next.definitionId().equals(previous.definitionId())
                    || next.remainingUses() != previous.remainingUses())
                throw new IllegalArgumentException("Reference identity cannot be transformed");
            boolean unchanged = next.location().equals(previous.location());
            boolean retiring = previous.location() instanceof ItemLocation.Held && next.location() instanceof ItemLocation.Consumed;
            if (!unchanged && !retiring) throw new IllegalArgumentException("Reference cannot be transferred");
        }
    }
}
