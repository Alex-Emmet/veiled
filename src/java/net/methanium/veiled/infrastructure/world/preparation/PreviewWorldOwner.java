package net.methanium.veiled.infrastructure.world.preparation;

import java.nio.file.Path;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldSource;
import net.methanium.veiled.infrastructure.world.api.RuntimeCreation;
import net.methanium.veiled.infrastructure.world.hosting.RuntimeLeaseRegistry;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.runtime.RuntimeMap;

final class PreviewWorldOwner {
    private final RuntimePreparationCoordinator preparations;
    private final RuntimeLeaseRegistry leases;
    private final RuntimeCreator creator;
    private final Path publicationStaging;

    PreviewWorldOwner(RuntimePreparationCoordinator preparations, RuntimeLeaseRegistry leases,
            RuntimeCreator creator, Path publicationStaging) {
        this.preparations = preparations;
        this.leases = leases;
        this.creator = creator;
        this.publicationStaging = publicationStaging;
    }

    RuntimeCreation openPreviewWorld(MapDefinition map, UUID viewer, PublishedMatchSource selected) {
        String safeMapId = map.id().toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9_.-]", "_");
        String id = "preview_" + viewer.toString().replace("-", "") + "_" + safeMapId
            + "_" + UUID.randomUUID().toString().replace("-", "");
        boolean lobby = map.kind() == MapKind.LOBBY;
        if (selected == null) {
            var source = lobby ? WorldSource.runtimeTemplate(map.worldTemplateId(), map.artifactRevision())
                : new WorldSource.Template(map.worldTemplateId(), map.artifactRevision());
            return creator.open(id, WorldPurpose.PREVIEW, viewer, map, source, () -> {});
        }
        return creator.open(id, WorldPurpose.PREVIEW, viewer, map, selected, publicationStaging,
            store -> new WorldSource.Template(map.worldTemplateId(), map.artifactRevision(), false, lobby, store), true, () -> {});
    }

    public CompletableFuture<Void> preparePreviewWorld(RuntimeMap runtime) {
        return preparations.preparePreviewWorld(runtime);
    }

    public CompletableFuture<PreparedSpatialRuntime> prepareCompiledPreview(RuntimeMap runtime,
            net.methanium.veiled.server.lobby.LobbyRelease release, net.methanium.veiled.spatial.SpatialContextId context,
            net.methanium.veiled.server.spatial.VoiceContributionSink sink) {
        leases.require(runtime, WorldPurpose.PREVIEW);
        return preparations.prepareSpatialWorld(runtime, release, context, sink);
    }
}
