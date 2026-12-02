package net.methanium.veiled.infrastructure.world;

import java.util.Optional;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapRepository;

public final class SelectedMapSource {
    private SelectedMapSource() {}

    // The repository projection is cached; artifact verification happens only on the worker.
    public static Optional<PublishedMatchSource> publication(MapRepository repository, MapDefinition definition) {
        return repository.sourcePublication(definition.id())
            .filter(publication -> publication.definition().worldTemplateId().equals(definition.worldTemplateId())
                && publication.definition().artifactRevision() == definition.artifactRevision())
            .map(publication -> new PublishedMatchSource(publication.definition(),
                repository.pathSourceHead(definition.id()).orElseThrow().mapId(), publication.operationId(),
                repository.publications().orElseThrow(), repository::pinPathSource));
    }
}
