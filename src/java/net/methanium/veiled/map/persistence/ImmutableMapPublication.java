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
    private UUID reuseFrom;
    private java.util.Set<ArtifactKind> reusedKinds = java.util.Set.of();

    public enum ArtifactDecision { REBUILD, VERIFIED_REUSE, OPTIONAL_ABSENT }

    public record ReusePlan(Revision source, MapDefinition definition, UUID publicationId, Digest worldSnapshot,
            java.util.Map<ArtifactKind, Compatibility> required, java.util.Map<ArtifactKind, Compatibility> optional,
            java.util.Set<ArtifactKind> preserved) {
        public ReusePlan {
            required = java.util.Map.copyOf(required);
            optional = java.util.Map.copyOf(optional);
            preserved = java.util.Set.copyOf(preserved);
        }

        public java.util.Map<ArtifactKind, ArtifactDecision> artifacts() {
            var decisions = new java.util.EnumMap<ArtifactKind, ArtifactDecision>(ArtifactKind.class);
            decisions.put(ArtifactKind.MAP_DEFINITION, ArtifactDecision.REBUILD);
            for (var kind : ArtifactKind.values()) {
                if (kind != ArtifactKind.MAP_DEFINITION) decisions.put(kind,
                    preserved.contains(kind) ? ArtifactDecision.VERIFIED_REUSE : ArtifactDecision.OPTIONAL_ABSENT);
            }
            return java.util.Map.copyOf(decisions);
        }
    }

    public static java.util.Optional<ReusePlan> planReuse(PublicationRepository repository, Revision source,
            MapDefinition candidate, PinnedNavigationIdentity navigation) throws IOException, SQLException {
        var head = repository.headId(source.mapId());
        if (head.isEmpty()) return java.util.Optional.empty();
        try (var lease = repository.leasePublication(head.orElseThrow())) {
            var checked = lease.checked();
            var previous = checked.manifest();
            if (!previous.intent().source().equals(source)) return java.util.Optional.empty();
            try (var opened = MapDefinitionPublication.open(repository, checked, candidate.id())) {
                var definition = opened.definition();
                if (!candidate.sameGeometryAs(definition) || candidate.artifactRevision() != definition.artifactRevision())
                    return java.util.Optional.empty();
            }
            var world = previous.intent().worldSnapshot();
            boolean navigationRequired = candidate.kind() == MapKind.LOBBY || navigation.hasAuthoredIntent();
            var binding = MapSaveTransaction.acousticBinding(candidate, previous.intent().id(), source.ordinal(),
                new PublicationRequirements(true, navigationRequired, true));
            var previousNavigation = previous.artifacts().get(ArtifactKind.NAVIGATION);
            int navigationFormat = previousNavigation != null
                    && PagedNavigationFile.stableDestinations(previousNavigation.compatibility().formatVersion())
                ? previousNavigation.compatibility().formatVersion() : PagedNavigationFile.FORMAT_VERSION;
            var artifacts = MapPublicationArtifacts.forMap(candidate,
                net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot.compatibility(
                    candidate.worldTemplateId(), candidate.artifactRevision(), world),
                AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, binding), navigationRequired,
                NavigationValidationReceipt.publicationCompatibility(navigationFormat,
                    PagedNavigationFile.movement(navigationFormat).id(), navigation));
            var preserved = java.util.EnumSet.noneOf(ArtifactKind.class);
            for (var kind : ArtifactKind.values()) {
                if (kind == ArtifactKind.MAP_DEFINITION) continue;
                var receipt = previous.artifacts().get(kind);
                var expected = artifacts.required().getOrDefault(kind, artifacts.optional().get(kind));
                if (receipt == null) {
                    if (artifacts.required().containsKey(kind)) return java.util.Optional.empty();
                } else {
                    if (!receipt.compatibility().equals(expected)) return java.util.Optional.empty();
                    preserved.add(kind);
                }
            }
            return java.util.Optional.of(new ReusePlan(source, candidate, previous.intent().id(), world,
                artifacts.required(), artifacts.optional(), preserved));
        }
    }

    public static ImmutableMapPublication beginReuse(PublicationRepository repository, ReusePlan plan,
            UUID operation, UUID actor) throws IOException, SQLException {
        var intent = new Intent(operation, actor, plan.source(), plan.worldSnapshot(), java.util.Optional.of(plan.publicationId()),
            Policy.CURRENT_DRAFT, plan.required(), plan.optional());
        if (repository.begin(intent).state() != State.PENDING) throw new SQLException("Publication reuse admission failed");
        var publication = new ImmutableMapPublication(repository, plan.definition(), intent, null,
            intent.required().containsKey(ArtifactKind.NAVIGATION));
        publication.reuseFrom = plan.publicationId();
        publication.reusedKinds = plan.preserved();
        return publication;
    }

    public boolean reusesArtifacts() { return reuseFrom != null; }

    void installReused() throws IOException, SQLException {
        if (reuseFrom == null) throw new IllegalStateException("Publication has no reuse plan");
        repository.reuse(intent, reusedKinds, reuseFrom);
        MapDefinitionPublication.install(repository, intent, definition);
    }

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
            NavigationValidationReceipt.publicationCompatibility(PagedNavigationFile.FORMAT_VERSION,
                PagedNavigationFile.movement(PagedNavigationFile.FORMAT_VERSION).id(), navigation));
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

    void installAcoustics(AcousticArtifactStore store, MapCompilationResult products, PreparationTrace trace, long queued)
            throws IOException, SQLException {
        if (products == null) throw new IOException("Publication requires captured compiler outputs");
        var topology = products.hasNavigationOutput() ? products.topology().requiringNavigation() : products.topology();
        try (var span = trace.enter(Stage.ACOUSTIC_PUBLICATION, queued, Stage.COMPILE_ADOPTION)) {
            store.installPublication(repository, intent, topology, acoustics, new IoCancellation());
            span.complete(1, 0);
        }
    }

    void installNavigation(MapCompilationResult products, PreparationTrace trace, long queued) throws IOException, SQLException {
        var staged = products.stagedNavigation().orElse(null);
        if (staged != null) {
            try (var span = trace.enter(Stage.NAVIGATION_PUBLICATION, queued, Stage.COMPILE_ADOPTION)) {
                staged.installPublication(repository, intent, definition.artifactRevision());
                span.complete(1, staged.encodedBytes());
            }
        } else if (products.hasNavigationOutput() || intent.required().containsKey(ArtifactKind.NAVIGATION)) {
            throw new IOException("Publication requires semantically validated staged navigation");
        }
    }

    void installDefinition(PreparationTrace trace, long queued) throws IOException, SQLException {
        try (var span = trace.enter(Stage.RECEIPT_VERIFICATION, queued, Stage.MEDIA_VALIDATION)) {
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
        return new MapRepository.PersistedDefinition(definition, false, intent.id(), intent.source());
    }
}
