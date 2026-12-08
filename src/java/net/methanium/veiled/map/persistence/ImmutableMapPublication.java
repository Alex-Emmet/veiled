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
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace;
import net.methanium.veiled.infrastructure.world.preparation.PreparationTrace.Stage;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.OpticalPublication;
import net.methanium.veiled.map.publication.PublicationProducts;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRequirements;

public final class ImmutableMapPublication {
    private final PublicationRepository repository;
    private final MapDefinition definition;
    private final Intent intent;
    private final AcousticValidationReceipt.Binding acoustics;
    private final boolean authoredPaths;
    private final PublicationPlanner.Plan reuse;

    public static ImmutableMapPublication beginReuse(PublicationRepository repository, PublicationPlanner.Plan plan,
            UUID operation, UUID actor) throws IOException, SQLException {
        var intent = new Intent(operation, actor, plan.source(), plan.worldSnapshot(), java.util.Optional.of(plan.previousPublication()),
            Policy.CURRENT_DRAFT, plan.required(), plan.optional());
        if (repository.begin(intent).state() != State.PENDING) throw new SQLException("Publication reuse admission failed");
        return new ImmutableMapPublication(repository, plan.definition(), intent, null,
            intent.required().containsKey(ArtifactKind.NAVIGATION), plan);
    }

    public boolean reusesArtifacts() { return reuse != null; }

    public boolean requiresCompilation() { return reuse == null || reuse.rebuildsNavigation(); }

    boolean rebuildsRuntimePreparation() {
        return reuse != null && reuse.products().get(ArtifactKind.RUNTIME_PREP) instanceof PublicationPlanner.ProductDecision.Rebuild;
    }

    boolean publishesOpticalCapture() {
        return reuse == null && intent.optional().containsKey(ArtifactKind.OPTICAL);
    }

    public MapDefinition compilationDefinition() {
        return reuse != null && reuse.rebuildsNavigation() ? definition.withArtifactRevision(definition.revision()) : definition;
    }

    void installReused() throws IOException, SQLException {
        if (reuse == null) throw new IllegalStateException("Publication has no reuse plan");
        repository.reuse(intent, reuse.reused(), reuse.previousPublication());
    }

    void installRuntimePreparation() throws Exception {
        if (!(reuse.products().get(ArtifactKind.ACOUSTIC) instanceof PublicationPlanner.ProductDecision.Reuse retained)
                || retained.product() == null) {
            throw new IOException("Runtime preparation requires verified retained acoustics");
        }
        try (var lease = repository.leasePublication(retained.previousPublication());
                var topology = AcousticArtifactStore.loadPublication(lease, retained.product(), new IoCancellation())) {
            RuntimePreparationPublication.install(repository, intent, definition, topology);
        }
    }

    private void installBoundDefinition() throws IOException, SQLException {
        var receipts = repository.installedArtifacts(intent);
        var products = new java.util.EnumMap<ArtifactKind, PublicationProducts.ProductRef>(ArtifactKind.class);
        reuse.products().forEach((kind, decision) -> {
            if (decision instanceof PublicationPlanner.ProductDecision.Reuse reused && reused.product() != null)
                products.put(kind, reused.product());
        });
        if (reuse.rebuildsNavigation()) {
            var kind = ArtifactKind.NAVIGATION;
            var receipt = receipts.get(kind);
            if (receipt == null) throw new IOException("Missing rebuilt navigation receipt");
            products.put(kind, new PublicationProducts.ProductRef(kind, receipt, definition.worldTemplateId(),
                compilationDefinition().artifactRevision()));
        }
        if (reuse.optical() != null) {
            MapDefinitionPublication.installOptical(repository, intent, definition, receipts, products, reuse.optical());
        } else {
            MapDefinitionPublication.install(repository, intent, definition, receipts, products);
        }
    }

    private ImmutableMapPublication(PublicationRepository repository, MapDefinition definition, Intent intent,
            AcousticValidationReceipt.Binding acoustics, boolean authoredPaths, PublicationPlanner.Plan reuse) {
        this.repository = repository;
        this.definition = definition;
        this.intent = intent;
        this.acoustics = acoustics;
        this.authoredPaths = authoredPaths;
        this.reuse = reuse;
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
        int format = navigation.formatVersion();
        return begin(repository, source, definition, operation, actor, worldSnapshot, worldContract, navigation.hasAuthoredIntent(),
            NavigationValidationReceipt.publicationCompatibility(format, PagedNavigationFile.movement(format).id(), navigation));
    }

    private static ImmutableMapPublication begin(PublicationRepository repository, Revision source, MapDefinition definition,
            UUID operation, UUID actor, Digest worldSnapshot, Compatibility worldContract, boolean authoredPaths,
            Compatibility navigation) throws IOException, SQLException {
        boolean navigationRequired = definition.kind() == MapKind.LOBBY || authoredPaths;
        var acoustics = MapSaveTransaction.acousticBinding(definition, operation, source.ordinal(),
            new PublicationRequirements(true, navigationRequired, true));
        var artifacts = MapPublicationArtifacts.forMap(definition, worldContract,
            AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, acoustics),
            navigationRequired, navigation, preparationSnapshot(repository, definition, worldSnapshot));
        artifacts.requestAuthoredOptical(repository, definition, worldSnapshot);
        artifacts.required().put(ArtifactKind.MAP_DEFINITION,
            MapDefinitionPublication.compatibility(definition, artifacts.optional().containsKey(ArtifactKind.OPTICAL)
                ? MapDefinitionEnvelope.BOUND_FORMAT : MapDefinitionEnvelope.OPTICAL_FORMAT));
        var head = repository.headId(source.mapId());
        var intent = new Intent(operation, actor, source, worldSnapshot, head, Policy.CURRENT_DRAFT,
            artifacts.required(), artifacts.optional());
        var outcome = repository.begin(intent);
        if (outcome.state() != State.PENDING) throw new SQLException("Publication admission " + outcome.state());
        return new ImmutableMapPublication(repository, definition, intent, acoustics, authoredPaths, null);
    }

    static Digest preparationSnapshot(PublicationRepository repository, MapDefinition map, Digest snapshot) {
        return map.kind() == MapKind.MATCH && repository.supports(ArtifactKind.RUNTIME_PREP) ? snapshot : null;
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
                staged.installPublication(repository, intent, compilationDefinition().artifactRevision());
                span.complete(1, staged.encodedBytes());
            }
        } else if (products.hasNavigationOutput() || intent.required().containsKey(ArtifactKind.NAVIGATION)) {
            throw new IOException("Publication requires semantically validated staged navigation");
        }
    }

    void installDefinition(MapCompilationResult products, PreparationTrace trace, long queued) throws IOException, SQLException {
        try (var span = trace.enter(Stage.RECEIPT_VERIFICATION, queued, Stage.MEDIA_VALIDATION)) {
            if (publishesOpticalCapture()) {
                var report = products.opticalReport();
                if (report != null && report.staticEvidence() != null) {
                    var world = repository.installedArtifacts(intent).get(ArtifactKind.MATCH_TEMPLATE);
                    OpticalPublication.install(repository, intent, definition, world, report.staticEvidence());
                }
                MapDefinitionPublication.install(repository, intent, definition);
            } else if (reuse == null) {
                var report = products.opticalReport();
                MapDefinitionPublication.installOptical(repository, intent, definition, null, java.util.Map.of(),
                    report == null ? null : report.staticEvidence());
            } else {
                installBoundDefinition();
            }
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
