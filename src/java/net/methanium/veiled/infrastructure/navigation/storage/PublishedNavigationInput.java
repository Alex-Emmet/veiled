package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.util.function.Function;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;

public record PublishedNavigationInput(PinnedNavigationIdentity identity, Source source, Receipt receipt) {
    @FunctionalInterface
    public interface Source {
        void read(Runnable checkpoint, Reader reader) throws IOException;
    }

    @FunctionalInterface
    public interface Reader {
        void read(View source) throws IOException;
    }

    public static PublishedNavigationInput capture(MapDefinition definition, Revision revision, Receipt receipt,
            Function<Revision, View> pin, Runnable checkpoint) throws IOException {
        int format = receipt.compatibility().formatVersion();
        var movement = PagedNavigationFile.movement(format).id();
        var legacy = NavigationValidationReceipt.publicationCompatibility(format, movement, NavigationValidationInput.from(definition));
        if (!PagedNavigationFile.stableDestinations(format) && receipt.compatibility().equals(legacy)) return null;

        if (pin == null || !PagedNavigationFile.shardedPaths(format)) {
            throw new InvalidNavigationArtifactException("Pinned navigation source is unavailable");
        }
        var source = new NavigationCompileSource(revision, () -> pin.apply(revision), false);
        try (var view = source.open()) {
            var identity = PinnedNavigationIdentity.capture(view, definition, format, checkpoint);
            var compatibility = NavigationValidationReceipt.publicationCompatibility(format, movement, identity);
            if (!receipt.compatibility().equals(compatibility)) {
                throw new InvalidNavigationArtifactException("Published navigation receipt differs from its pinned source");
            }
            return new PublishedNavigationInput(identity, (check, reader) -> {
                try (var pinned = source.open()) {
                    reader.read(pinned);
                }
            }, receipt);
        }
    }
}
