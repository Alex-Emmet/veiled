package net.methanium.veiled.server.runtime;

import net.methanium.veiled.server.*;

import net.methanium.veiled.server.runtime.*;

import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;
import java.util.List;
import java.util.Optional;
import java.util.function.Supplier;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.CatalogueEntry;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.PublicationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Verification;
import net.methanium.veiled.infrastructure.world.ResolvedMatchSource;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.infrastructure.world.WorldHost;
import net.methanium.veiled.infrastructure.world.WorldPurpose;
import net.methanium.veiled.infrastructure.world.WorldState;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionMigration;
import net.methanium.veiled.map.persistence.MapRepository;
import net.methanium.veiled.map.persistence.MapSaveRecovery;
import net.methanium.veiled.map.packageio.InstalledPackageRegistry;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.ValidationIssue;

public final class MatchMapSourceAccess {
    private final MapRepository maps;
    private final boolean installedSources;
    private final Supplier<InstalledPackageRegistry.Lease> source;
    private final Supplier<InstalledMapSelection> selection;
    private final Supplier<WorldHost> worldHost;
    private final Supplier<WorldTemplateStore> templates;
    private final Supplier<MapSaveRecovery> recovery;
    private final MatchPublicationAvailability publicationAvailability;

    public MatchMapSourceAccess(MapRepository maps, boolean installedSources, Supplier<InstalledPackageRegistry.Lease> source,
            Supplier<InstalledMapSelection> selection, Supplier<WorldHost> worldHost,
            Supplier<WorldTemplateStore> templates, Supplier<MapSaveRecovery> recovery) {
        this.maps = maps;
        this.installedSources = installedSources;
        this.source = source;
        this.selection = selection;
        this.worldHost = worldHost;
        this.templates = templates;
        this.recovery = recovery;
        this.publicationAvailability = new MatchPublicationAvailability(new MatchPublicationAvailability.Catalogue() {
            @Override public Collection<CatalogueEntry> entries() { return maps.sourceVerificationEntries(); }
            @Override public Verification verify(PublicationIdentity identity) throws Exception {
                return maps.verifyPublication(identity);
            }
            @Override public boolean setVerificationInProgress(PublicationIdentity identity, boolean inProgress) {
                return maps.setPublicationVerificationInProgress(identity, inProgress);
            }
            @Override public boolean settle(PublicationIdentity identity, Verification result) {
                return maps.settlePublicationVerification(identity, result);
            }
        }, check -> worldHost.get().submitArtifactJob(PerformanceStage.ACOUSTIC_ARTIFACT_READ, check));
    }

    public ResolvedMatchSource retainMatchSource() {
        return installedSources ? new ResolvedMatchSource(source.get().retain()) : null;
    }

    public void releaseAbortedMatchSource(ResolvedMatchSource source) {
        source.requestRelease().whenComplete((ignored, failure) -> {
            if (failure != null) net.methanium.veiled.Veiled.LOGGER.warn("Unable to release aborted match source", failure);
        });
    }

    public PublishedMatchSource publishedMatchSource(MapDefinition map) {
        if (installedSources) return null;
        if (maps.pathSourceHead(map.id()).isEmpty()) return null;
        return net.methanium.veiled.infrastructure.world.SelectedMapSource.publication(maps, map)
            .filter(publication -> map.equals(publication.definition()))
            .orElseThrow(() -> new IllegalStateException("Selected match publication changed"));
    }

    public boolean usesPublishedMatchSource(MapDefinition map) {
        return !installedSources && maps.pathSourceHead(map.id()).isPresent();
    }

    public Optional<WorldState> publishedMatchState(MapDefinition map) {
        if (!usesPublishedMatchSource(map)) return Optional.empty();
        var availability = maps.sourceCatalogueEntry(map.id()).map(CatalogueEntry::availability).orElse(null);
        if (availability == PathSourceStorage.Availability.UNVERIFIED || availability == PathSourceStorage.Availability.VERIFYING)
            return Optional.of(WorldState.PENDING);
        return Optional.of(maps.sourcePublication(map.id()).filter(value -> map.equals(value.definition()) && value.matchArtifacts())
            .isPresent() ? WorldState.AVAILABLE : WorldState.UNAVAILABLE);
    }

    public Optional<ValidationIssue> unavailablePublicationIssue(String id) {
        return installedSources ? Optional.empty() : maps.sourceCatalogueEntry(id).flatMap(MatchMapSourceAccess::publicationIssue);
    }

    public static Optional<ValidationIssue> publicationIssue(CatalogueEntry entry) {
        return switch (entry.availability()) {
            case READY -> Optional.empty();
            case UNVERIFIED, VERIFYING -> Optional.of(new ValidationIssue(IssueSeverity.ERROR, "map.publication.verifying", "mapId"));
            case UNAVAILABLE -> Optional.of(new ValidationIssue(IssueSeverity.ERROR, "map.publication.unavailable", "mapId",
                List.of(Objects.toString(entry.diagnostic(), ""))));
        };
    }

    public boolean advancePublicationAvailability(long tick, String selectedMap) {
        return !installedSources && publicationAvailability.advance(tick, selectedMap);
    }

    public CompletableFuture<Void> closePublicationAvailability() {
        return publicationAvailability.close();
    }

    public String hostedMapId() {
        var current = selection.get();
        return current == null ? null : current.mapId();
    }

    public MapDefinition matchMap(String id) {
        if (!installedSources) return maps.get(id);
        var current = source.get();
        return current != null && current.definition().id().equals(id) ? current.definition() : null;
    }

    public MapDefinition requireMatchMap(String id) {
        var map = matchMap(id);
        if (map == null) {
            var issue = unavailablePublicationIssue(id);
            if (issue.isPresent()) {
                var unavailable = issue.orElseThrow();
                throw VeiledOperationException.translated("validation.veiled." + unavailable.code(), unavailable.arguments().toArray());
            }
            throw VeiledOperationException.translated("error.veiled.map.unknown_id", id);
        }
        return map;
    }

    public Collection<MapDefinition> matchMaps() {
        if (!installedSources) return maps.all();
        var current = source.get();
        return current == null ? List.of() : List.of(current.definition());
    }

    public boolean hasUsableMapWorld(MapDefinition map) {
        return !recovery.get().blocksMap(map.id()) && !MapDefinitionMigration.isLegacyWorldReference(map)
            && worldHost.get().templateState(map) == WorldState.AVAILABLE;
    }

    public WorldState mapWorldState(MapDefinition map, WorldPurpose purpose) {
        return worldHost.get().templateState(map, purpose);
    }

    public WorldTemplateStore.TemplateValidation validateMapTemplate(MapDefinition map) {
        return templates.get().validate(map.worldTemplateId(), map.artifactRevision(), true);
    }

    public String mapRecoveryProblem(String mapId) { return recovery.get().problemForMap(mapId); }
}
