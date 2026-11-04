package net.methanium.veiled.game.economy;

import java.util.Map;
import java.util.Set;
import net.methanium.veiled.game.item.ItemKind;

public record OfferPolicy(Set<ItemKind> alwaysOffered, Map<ItemKind, Integer> specialistWeights,
        int specialistOfferCount) {
    public OfferPolicy {
        alwaysOffered = Set.copyOf(alwaysOffered);
        specialistWeights = Map.copyOf(specialistWeights);
        if (specialistOfferCount < 0 || specialistWeights.values().stream().anyMatch(weight -> weight == null || weight < 1)) {
            throw new IllegalArgumentException("Invalid offer policy");
        }
    }

    public static OfferPolicy standard() {
        return new OfferPolicy(Set.of(ItemKind.NOTEBOOK, ItemKind.SEAL, ItemKind.DOCUMENT_FOLDER,
            ItemKind.CAMERA, ItemKind.FILM_BW, ItemKind.FILM_COLOR), Map.of(
                ItemKind.LENS, 1, ItemKind.FLASHBULB, 1, ItemKind.CROWBAR, 1,
                ItemKind.LOCKPICK, 1, ItemKind.FINGERPRINT_POWDER, 1, ItemKind.LANTERN, 1), 3);
    }
}
