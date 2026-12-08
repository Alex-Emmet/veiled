package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.publication.PublicationRepository.*;

import java.io.IOException;
import java.sql.SQLException;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.world.compilation.RuntimePreparationPublication;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationProducts.ProductRef;
import net.methanium.veiled.map.publication.PublicationRepository;
import net.methanium.veiled.map.publication.PublicationRequirements;
import net.methanium.veiled.map.validation.StaticOpticalEvidence;

/** Decides each publication product independently from the exact previous head lease. */
public final class PublicationPlanner {
    public sealed interface ProductDecision {
        record Rebuild(Compatibility expected) implements ProductDecision {}
        record Reuse(UUID previousPublication, Receipt receipt, ProductRef product) implements ProductDecision {}
        record OptionalAbsent() implements ProductDecision {}
    }

    public record Plan(Revision source, MapDefinition definition, UUID previousPublication, Digest worldSnapshot,
            Map<ArtifactKind, Compatibility> required, Map<ArtifactKind, Compatibility> optional,
            Map<ArtifactKind, ProductDecision> products, Digest sealedWorldIdentity, StaticOpticalEvidence optical) {
        public Plan {
            required = Map.copyOf(required);
            optional = Map.copyOf(optional);
            products = Map.copyOf(products);
        }

        public Set<ArtifactKind> reused() {
            var kinds = EnumSet.noneOf(ArtifactKind.class);
            products.forEach((kind, decision) -> {
                if (decision instanceof ProductDecision.Reuse) kinds.add(kind);
            });
            return kinds;
        }

        public boolean matchesSealedWorld(Digest identity) {
            return identity != null && identity.equals(sealedWorldIdentity);
        }

        public boolean rebuildsNavigation() {
            return products.get(ArtifactKind.NAVIGATION) instanceof ProductDecision.Rebuild;
        }
    }

    private PublicationPlanner() {}

    static ProductDecision decide(Compatibility expected, boolean required, UUID previousId, Receipt previous, ProductRef product) {
        if (!required && previous == null) return new ProductDecision.OptionalAbsent();
        if (previous != null && previous.compatibility().equals(expected)) return new ProductDecision.Reuse(previousId, previous, product);
        return new ProductDecision.Rebuild(expected);
    }

    /** Empty when the captured geometry or the retained products require a full rebuild. */
    public static Optional<Plan> plan(PublicationRepository repository, Revision source, MapDefinition candidate,
            PinnedNavigationIdentity navigation) throws IOException, SQLException {
        var head = repository.headId(source.mapId());
        if (head.isEmpty()) return Optional.empty();
        try (var lease = repository.leasePublication(head.orElseThrow())) {
            var previous = lease.checked().manifest();
            boolean sameSource = previous.intent().source().equals(source);
            if (!sameSource && candidate.kind() != MapKind.MATCH) return Optional.empty();
            Map<ArtifactKind, ProductRef> products = new EnumMap<>(ArtifactKind.class);
            StaticOpticalEvidence optical;
            try (var opened = MapDefinitionPublication.open(lease, candidate.id())) {
                var definition = opened.definition();
                if (!candidate.sameGeometryAs(definition) || candidate.artifactRevision() != definition.artifactRevision())
                    return Optional.empty();
                boolean separateOptical = previous.artifacts().containsKey(ArtifactKind.OPTICAL);
                if (separateOptical && opened.optical().capture() == null) return Optional.empty();
                optical = separateOptical ? null : opened.optical().capture();
                for (var kind : ArtifactKind.values()) {
                    var product = opened.products().find(kind);
                    if (product != null) products.put(kind, product);
                }
            }

            var world = previous.intent().worldSnapshot();
            boolean navigationRequired = candidate.kind() == MapKind.LOBBY || navigation.hasAuthoredIntent();
            if (!sameSource && !navigationRequired) return Optional.empty();
            var binding = MapSaveTransaction.acousticBinding(candidate, previous.intent().id(), source.ordinal(),
                new PublicationRequirements(true, navigationRequired, true));
            var previousNavigation = previous.artifacts().get(ArtifactKind.NAVIGATION);
            int navigationFormat = sameSource && previousNavigation != null
                    && navigation.formatVersion() == PagedNavigationFile.FORMAT_VERSION
                    && PagedNavigationFile.stableDestinations(previousNavigation.compatibility().formatVersion())
                ? previousNavigation.compatibility().formatVersion() : navigation.formatVersion();
            var previousWorld = previous.artifacts().get(ArtifactKind.MATCH_TEMPLATE);
            var sealedWorld = PublishedWorldSnapshot.sealedCompatibility(candidate.worldTemplateId(), candidate.artifactRevision(), world);
            boolean sealed = previousWorld != null && previousWorld.blob().mediaKind().equals(PublishedWorldSnapshot.MEDIA_KIND)
                && previousWorld.compatibility().equals(sealedWorld);
            var worldContract = sealed ? sealedWorld
                : PublishedWorldSnapshot.compatibility(candidate.worldTemplateId(), candidate.artifactRevision(), world);
            var artifacts = MapPublicationArtifacts.forMap(candidate, worldContract,
                AcousticArtifactStore.publicationCompatibility(PagedAcousticFile.FORMAT_VERSION, binding), navigationRequired,
                NavigationValidationReceipt.publicationCompatibility(navigationFormat,
                    PagedNavigationFile.movement(navigationFormat).id(), navigation),
                ImmutableMapPublication.preparationSnapshot(repository, candidate, world));
            artifacts.requestAuthoredOptical(repository, candidate, world);

            var required = new EnumMap<ArtifactKind, Compatibility>(artifacts.required());
            required.put(ArtifactKind.MAP_DEFINITION,
                MapDefinitionPublication.compatibility(candidate,
                    optical == null ? MapDefinitionEnvelope.BOUND_FORMAT : MapDefinitionEnvelope.OPTICAL_FORMAT));
            var decisions = new EnumMap<ArtifactKind, ProductDecision>(ArtifactKind.class);
            decisions.put(ArtifactKind.MAP_DEFINITION, new ProductDecision.Rebuild(required.get(ArtifactKind.MAP_DEFINITION)));
            for (var kind : ArtifactKind.values()) {
                if (kind == ArtifactKind.MAP_DEFINITION) continue;
                boolean needed = required.containsKey(kind);
                var expected = needed ? required.get(kind) : artifacts.optional().get(kind);
                if (expected == null) continue;
                var previousReceipt = kind == ArtifactKind.NAVIGATION && !sameSource
                    ? null : previous.artifacts().get(kind);
                if (kind == ArtifactKind.RUNTIME_PREP && !RuntimePreparationPublication.matchesReceipt(previousReceipt, expected)) {
                    previousReceipt = null;
                }
                boolean requested = kind == ArtifactKind.OPTICAL
                    && !expected.equals(previous.intent().compatibility(kind));
                var decision = decide(expected, needed || requested, previous.intent().id(), previousReceipt, products.get(kind));
                if (decision instanceof ProductDecision.Rebuild) {
                    boolean canRebuild = needed && candidate.kind() == MapKind.MATCH && switch (kind) {
                        case NAVIGATION -> navigationFormat == navigation.formatVersion();
                        case RUNTIME_PREP -> products.containsKey(ArtifactKind.ACOUSTIC)
                            && AcousticArtifactStore.supportsPagedPublication(products.get(ArtifactKind.ACOUSTIC).receipt());
                        default -> false;
                    };
                    if (!canRebuild) return Optional.empty();
                }
                decisions.put(kind, decision);
            }
            return Optional.of(new Plan(source, candidate, previous.intent().id(), world, required, artifacts.optional(),
                decisions, sealed ? previousWorld.validationResult() : null, optical));
        }
    }
}
