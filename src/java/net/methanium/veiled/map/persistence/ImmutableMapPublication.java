package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.IOException;
import java.sql.SQLException;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRequirements;

public final class ImmutableMapPublication {
    private final PublicationRepository repository;
    private final MapDefinition definition;
    private final Intent intent;
    private final AcousticValidationReceipt.Binding acoustics;
    private final boolean authoredPaths;

    private ImmutableMapPublication(PublicationRepository repository, MapDefinition definition, Intent intent,
            AcousticValidationReceipt.Binding acoustics, boolean authoredPaths) {
        this.repository = repository;
        this.definition = definition;
        this.intent = intent;
        this.acoustics = acoustics;
        this.authoredPaths = authoredPaths;
    }

    public static ImmutableMapPublication begin(PublicationRepository repository, Revision source, MapDefinition definition,
            UUID operation, UUID actor, Digest worldSnapshot, Compatibility worldContract) throws IOException, SQLException {
        var navigation = NavigationValidationInput.from(definition);
        return begin(repository, source, definition, operation, actor, worldSnapshot, worldContract, navigation.hasPaths(),
            NavigationValidationReceipt.publicationCompatibility(PagedNavigationFile.SHARDED_ROUTED_FORMAT,
                NavigationGraph.STANDARD_PLAYER, navigation));
    }

    public static ImmutableMapPublication begin(PublicationRepository repository, Revision source, MapDefinition definition,
            UUID operation, UUID actor, Digest worldSnapshot, Compatibility worldContract, PinnedNavigationIdentity navigation)
            throws IOException, SQLException {
        return begin(repository, source, definition, operation, actor, worldSnapshot, worldContract, navigation.hasAuthoredIntent(),
            NavigationValidationReceipt.publicationCompatibility(PagedNavigationFile.STABLE_DESTINATION_FORMAT,
                NavigationGraph.STANDARD_PLAYER, navigation));
    }

    private static ImmutableMapPublication begin(PublicationRepository repository, Revision source, MapDefinition definition,
            UUID operation, UUID actor, Digest worldSnapshot, Compatibility worldContract, boolean authoredPaths,
            Compatibility navigation) throws IOException, SQLException {
        boolean navigationRequired = definition.kind() == MapKind.LOBBY || authoredPaths;
        var acoustics = MapSaveTransaction.acousticBinding(definition, operation, source.ordinal(),
            new PublicationRequirements(true, navigationRequired, true));
        var artifacts = MapPublicationArtifacts.forMap(definition, worldContract,
            AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, acoustics),
            navigationRequired, navigation);
        var head = repository.head(source.mapId()).map(current -> current.manifest().intent().id());
        var intent = new Intent(operation, actor, source, worldSnapshot, head, Policy.CURRENT_DRAFT,
            artifacts.required(), artifacts.optional());
        var outcome = repository.begin(intent);
        if (outcome.state() != State.PENDING) throw new SQLException("Publication admission " + outcome.state());
        return new ImmutableMapPublication(repository, definition, intent, acoustics, authoredPaths);
    }

    public PublicationRepository repository() { return repository; }
    public MapDefinition definition() { return definition; }
    public Intent intent() { return intent; }
    public boolean hasAuthoredPaths() { return authoredPaths; }

    void installCompiled(AcousticArtifactStore store, MapCompilationResult products, PreparationTrace trace)
            throws IOException, SQLException {
        if (products == null) throw new IOException("Publication requires captured compiler outputs");
        var topology = products.hasNavigationOutput() ? products.topology().requiringNavigation() : products.topology();
        try (var span = trace.enter(Stage.ACOUSTIC_PUBLICATION, trace.now(), Stage.WORLD_PUBLICATION)) {
            store.installPublication(repository, intent, topology, acoustics, new IoCancellation());
            span.complete(1, 0);
        }
        var staged = products.stagedNavigation().orElse(null);
        if (staged != null) {
            try (var span = trace.enter(Stage.NAVIGATION_PUBLICATION, trace.now(), Stage.ACOUSTIC_PUBLICATION)) {
                staged.installPublication(repository, intent, definition.artifactRevision());
                span.complete(1, staged.encodedBytes());
            }
        } else if (products.hasNavigationOutput() || intent.required().containsKey(ArtifactKind.NAVIGATION)) {
            throw new IOException("Publication requires semantically validated staged navigation");
        }
        try (var span = trace.enter(Stage.RECEIPT_VERIFICATION, trace.now(), Stage.ACOUSTIC_PUBLICATION, Stage.NAVIGATION_PUBLICATION)) {
            MapDefinitionPublication.install(repository, intent, definition);
            span.complete(1, 0);
        }
    }

    Attempt commit() throws IOException, SQLException {
        return repository.publish(intent);
    }

    Outcome cancel() throws SQLException {
        return repository.cancel(intent);
    }

    MapRepository.PersistedDefinition ownerReceipt() {
        return new MapRepository.PersistedDefinition(definition, false, intent.id());
    }
}
