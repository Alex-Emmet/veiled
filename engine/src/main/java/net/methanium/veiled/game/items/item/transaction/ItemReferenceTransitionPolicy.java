package net.methanium.veiled.game.items.item.transaction;

import net.methanium.veiled.game.items.item.definitions.ItemDefinitionRegistry;
import net.methanium.veiled.game.items.item.definitions.ItemUsageScope;
import net.methanium.veiled.game.items.item.model.ItemLocation;
import net.methanium.veiled.game.items.item.model.MatchItem;

final class ItemReferenceTransitionPolicy {
    private ItemReferenceTransitionPolicy() {}

    static void validate(ItemDefinitionRegistry definitions, MatchItem previous, MatchItem next) {
        boolean reference = definitions.require(next.definitionId()).scope() == ItemUsageScope.OBSERVER_REFERENCE;
        boolean wasReference = previous != null
            && definitions.require(previous.definitionId()).scope() == ItemUsageScope.OBSERVER_REFERENCE;
        if (!reference && !wasReference) return;

        if (previous == null) {
            if (!(next.location() instanceof ItemLocation.Held)) throw new IllegalArgumentException("Reference must be issued to a holder");
            return;
        }

        if (!reference || !wasReference || !next.definitionId().equals(previous.definitionId())
                || next.remainingUses() != previous.remainingUses()) {
            throw new IllegalArgumentException("Reference identity cannot be transformed");
        }

        boolean unchanged = next.location().equals(previous.location());
        boolean retiring = previous.location() instanceof ItemLocation.Held && next.location() instanceof ItemLocation.Consumed;
        if (!unchanged && !retiring) throw new IllegalArgumentException("Reference cannot be transferred");
    }
}
