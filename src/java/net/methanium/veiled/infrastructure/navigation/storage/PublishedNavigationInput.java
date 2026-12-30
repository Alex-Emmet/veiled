package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.util.function.Function;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;
import net.methanium.veiled.spatial.navigation.InvalidNavigationArtifactException;

public record PublishedNavigationInput(PinnedNavigationIdentity identity, Receipt receipt) {
    /** Null if the receipt was issued for the map definition itself instead of a pinned source. */
    public static PublishedNavigationInput capture(MapDefinition definition, Revision revision, Receipt receipt,
            Function<Revision, View> pin, Runnable checkpoint) throws IOException {
        if (receipt.compatibility().equals(NavigationValidationReceipt.publicationCompatibility(NavigationValidationInput.from(definition))))
            return null;

        if (pin == null) throw new InvalidNavigationArtifactException("Pinned navigation source is unavailable");
        try (var view = new NavigationCompileSource(revision, () -> pin.apply(revision), false).open()) {
            var identity = PinnedNavigationIdentity.capture(view, definition, checkpoint);
            if (!receipt.compatibility().equals(NavigationValidationReceipt.publicationCompatibility(identity)))
                throw new InvalidNavigationArtifactException("Published navigation receipt differs from its pinned source. Republish the map.");
            return new PublishedNavigationInput(identity, receipt);
        }
    }
}
