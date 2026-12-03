package net.methanium.veiled.infrastructure.persistence.h2;

import java.io.IOException;
import java.io.InterruptedIOException;
import java.sql.SQLException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Availability;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.CatalogueEntry;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Publication;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.PublicationIdentity;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.TemplateReference;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage.Verification;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.persistence.PathSourceRepository.RepositoryFailure;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;

final class SourceMapCatalogue {
    private final H2PublicationRepository repository;
    private final java.util.function.Predicate<String> retired;
    private final Map<String, CatalogueEntry> catalogueEntries = new ConcurrentHashMap<>();
    private final Map<String, Publication> publications = new ConcurrentHashMap<>();
    private final Map<String, String> templateReferences = new HashMap<>();
    private final List<CompletableFuture<Void>> retiredPublications = new ArrayList<>();
    private List<CatalogueEntry> verificationEntries;
    private boolean closed;

    SourceMapCatalogue(H2PublicationRepository repository, java.util.function.Predicate<String> retired) {
        this.repository = repository;
        this.retired = retired;
    }

    void install(Map<String, Manifest> retained, Map<String, Publication> ready) {
        publications.putAll(ready);
        ready.forEach((name, publication) -> templateReferences.put(name, publication.definition().worldTemplateId()));
        retained.forEach((name, manifest) -> catalogueEntries.put(name, new CatalogueEntry(
            new PublicationIdentity(name, manifest.intent().id(), manifest.intent().source()),
            publications.containsKey(name) ? Availability.READY : Availability.UNVERIFIED, null)));
    }

    Optional<MapDefinition> persistedPublication(String mapId) {
        return Optional.ofNullable(publications.get(mapId)).map(Publication::definition);
    }

    Optional<CatalogueEntry> catalogueEntry(String name) {
        return retired.test(name) ? Optional.empty() : Optional.ofNullable(retainedEntry(name));
    }

    CatalogueEntry retainedEntry(String name) { return catalogueEntries.get(name); }

    Collection<CatalogueEntry> catalogueEntries() {
        return catalogueEntries.values().stream().filter(entry -> !retired.test(entry.identity().name()))
            .sorted(Comparator.comparing(entry -> entry.identity().name())).toList();
    }

    synchronized Collection<CatalogueEntry> verificationEntries() {
        if (verificationEntries == null) {
            verificationEntries = catalogueEntries.values().stream().filter(entry -> {
                String name = entry.identity().name();
                return !retired.test(name) || !templateReferences.containsKey(name);
            }).sorted(Comparator.comparing(entry -> entry.identity().name())).toList();
        }
        return verificationEntries;
    }

    synchronized void invalidateVerificationEntries() {
        verificationEntries = null;
    }

    synchronized TemplateReference templateReference(String templateId, String except) {
        var result = TemplateReference.NONE;
        for (var name : catalogueEntries.keySet()) {
            if (name.equals(except)) continue;
            String reference = templateReferences.get(name);
            if (reference == null) result = TemplateReference.UNVERIFIED;
            else if (reference.equals(templateId)) return TemplateReference.SHARED;
        }
        return result;
    }

    Verification verifyPublication(PublicationIdentity identity) throws SQLException, InterruptedIOException {
        if (retired.test(identity.name())) return verifyTemplateReference(identity, null);

        try (var lease = repository.leasePublication(identity.operationId())) {
            var manifest = lease.checked().manifest();
            if (!manifest.intent().source().equals(identity.source())) {
                throw new IOException("Publication source differs for " + identity.name());
            }
            var opened = MapDefinitionPublication.open(lease, identity.name());
            return new Verification(new Publication(opened.definition(), identity.operationId(), identity.source(),
                opened.cartography(), matchArtifacts(manifest)), null);
        } catch (IOException failure) {
            if (failure instanceof InterruptedIOException interrupted) throw interrupted;
            return verifyTemplateReference(identity, diagnostic(failure));
        }
    }

    private Verification verifyTemplateReference(PublicationIdentity identity, String diagnostic)
            throws SQLException, InterruptedIOException {
        var manifest = repository.committedManifest(identity.operationId()).orElse(null);
        if (manifest == null || !manifest.intent().source().equals(identity.source())) {
            return new Verification(null, diagnostic);
        }
        try {
            String template = MapDefinitionPublication.readTemplateReference(repository, manifest, identity.name());
            return new Verification(null, diagnostic, template);
        } catch (IOException failure) {
            if (failure instanceof InterruptedIOException interrupted) throw interrupted;
            return new Verification(null, diagnostic == null ? diagnostic(failure) : diagnostic);
        }
    }

    private static String diagnostic(IOException failure) {
        return java.util.Objects.toString(failure.getMessage(), failure.getClass().getSimpleName());
    }

    synchronized boolean setVerificationInProgress(PublicationIdentity identity, boolean inProgress) {
        var current = catalogueEntry(identity.name()).orElse(null);
        var expected = inProgress ? Availability.UNVERIFIED : Availability.VERIFYING;
        if (closed || current == null || !current.identity().equals(identity) || current.availability() != expected) {
            return false;
        }
        var next = inProgress ? Availability.VERIFYING : Availability.UNVERIFIED;
        catalogueEntries.put(identity.name(), new CatalogueEntry(identity, next, null));
        invalidateVerificationEntries();
        return true;
    }

    synchronized boolean settleVerification(PublicationIdentity identity, Verification result) {
        var name = identity.name();
        var current = retainedEntry(name);
        boolean retiredMap = retired.test(name);
        if (closed || current == null || !current.identity().equals(identity)) {
            trackRetirement(result.retire());
            return false;
        }
        if (!isDurableHead(identity, retiredMap)) {
            templateReferences.remove(name);
            invalidateVerificationEntries();
            trackRetirement(result.retire());
            return setVerificationInProgress(identity, false);
        }

        if (result.templateId() == null) templateReferences.remove(name);
        else templateReferences.put(name, result.templateId());
        invalidateVerificationEntries();
        if (retiredMap) {
            trackRetirement(result.retire());
            return false;
        }

        var ready = result.publication();
        var next = new CatalogueEntry(identity, ready == null ? Availability.UNAVAILABLE : Availability.READY, result.diagnostic());
        catalogueEntries.put(identity.name(), next);
        if (ready == null) {
            retirePublication(publications.remove(identity.name()));
        } else if (publications.putIfAbsent(identity.name(), ready) != null) {
            trackRetirement(result.retire());
        }
        return !next.equals(current);
    }

    private boolean isDurableHead(PublicationIdentity identity, boolean retained) {
        try {
            var source = identity.source().mapId();
            var head = retained ? repository.retainedHeadId(source) : repository.headId(source);
            return head.filter(identity.operationId()::equals).isPresent();
        } catch (SQLException failure) {
            Veiled.LOGGER.warn("Could not confirm publication head for {}", identity.name(), failure);
            return false;
        }
    }

    private static boolean matchArtifacts(Manifest manifest) {
        return manifest.artifacts().keySet().containsAll(Set.of(
            ArtifactKind.MAP_DEFINITION, ArtifactKind.MATCH_TEMPLATE, ArtifactKind.ACOUSTIC));
    }

    Optional<Publication> published(String mapId) {
        return retired.test(mapId) ? Optional.empty() : Optional.ofNullable(publications.get(mapId));
    }

    Collection<MapDefinition> catalogue() {
        return publications.values().stream().map(Publication::definition).filter(map -> !retired.test(map.id()))
            .sorted(Comparator.comparing(MapDefinition::id)).toList();
    }

    synchronized void adoptPublication(MapDefinition definition, UUID operationId, Revision source) {
        var identity = new PublicationIdentity(definition.id(), operationId, source);
        if (!isDurableHead(identity, false)) throw new RepositoryFailure("Publication is no longer the committed head");
        Manifest manifest;
        try {
            manifest = repository.committedManifest(operationId).orElseThrow();
        } catch (SQLException failure) {
            throw new RepositoryFailure("Could not read committed publication " + operationId, failure);
        }
        if (!manifest.intent().source().equals(source)) throw new RepositoryFailure("Publication source differs");

        var current = publications.get(definition.id());
        if (current == null || current.definition().revision() < definition.revision()) {
            var backing = CartographyReadLease.retainDocument(definition.cartography());
            publications.put(definition.id(), new Publication(definition, operationId, source, backing, matchArtifacts(manifest)));
            templateReferences.put(definition.id(), definition.worldTemplateId());
            catalogueEntries.put(definition.id(), new CatalogueEntry(identity, Availability.READY, null));
            invalidateVerificationEntries();
            retirePublication(current);
        } else if (current.definition().revision() == definition.revision()
                && (!current.operationId().equals(operationId) || !current.source().equals(source)
                    || !current.definition().equals(definition))) {
            throw new RepositoryFailure("Conflicting publication adoption for " + definition.id());
        }
    }

    private void retirePublication(Publication publication) {
        if (publication == null) return;
        trackRetirement(publication.cartography().retire());
    }

    private void trackRetirement(CompletableFuture<Void> receipt) {
        retiredPublications.removeIf(previous -> previous.isDone() && !previous.isCompletedExceptionally());
        if (!receipt.isDone() || receipt.isCompletedExceptionally()) retiredPublications.add(receipt);
    }

    synchronized CompletableFuture<Void> retireAll() {
        closed = true;
        retiredPublications.add(releasePublications(publications));
        publications.clear();
        return CompletableFuture.allOf(retiredPublications.toArray(CompletableFuture[]::new));
    }

    static Map<String, Revision> mergeHeads(Map<String, Revision> imported, Map<String, Revision> named) throws IOException {
        var merged = new HashMap<>(imported);
        for (var entry : named.entrySet()) {
            if (!MapIds.valid(entry.getKey())) throw new IOException("Invalid named source map");
            var previous = merged.putIfAbsent(entry.getKey(), entry.getValue());
            if (previous != null && !previous.equals(entry.getValue())) throw new IOException("Conflicting named source map");
        }

        var sources = new HashSet<UUID>();
        for (var head : merged.values()) {
            if (!sources.add(head.mapId())) throw new IOException("Source map has more than one name");
        }
        return merged;
    }

    static Map<String, Manifest> loadPublicationMetadata(H2PublicationRepository repository, Map<String, Revision> sources)
            throws IOException, SQLException {
        var retained = new HashMap<String, Manifest>();
        for (var entry : sources.entrySet()) {
            var id = repository.retainedHeadId(entry.getValue().mapId());
            if (id.isEmpty()) continue;

            var manifest = repository.committedManifest(id.orElseThrow()).orElseThrow(() ->
                new IOException("Publication head is not committed for " + entry.getKey()));
            if (!manifest.intent().source().mapId().equals(entry.getValue().mapId())
                    || !manifest.artifacts().containsKey(ArtifactKind.MAP_DEFINITION)) {
                throw new IOException("Publication head metadata differs for " + entry.getKey());
            }
            retained.put(entry.getKey(), manifest);
        }
        return retained;
    }

    static Map<String, Publication> loadPublications(H2PublicationRepository repository, Map<String, Revision> sources)
            throws IOException, SQLException {
        var result = new HashMap<String, Publication>();
        try {
            // Activated generations must still verify the retained publication after retirement.
            for (var entry : sources.entrySet()) {
                String mapId = entry.getKey();
                var head = repository.retainedHead(entry.getValue().mapId());
                if (head.isPresent()) {
                    var checked = head.orElseThrow();
                    var intent = checked.manifest().intent();
                    var opened = MapDefinitionPublication.open(repository, checked, mapId);
                    result.put(mapId, new Publication(opened.definition(), intent.id(), intent.source(), opened.cartography(),
                        matchArtifacts(checked.manifest())));
                }
            }
            return result;
        } catch (IOException | SQLException | RuntimeException | Error failure) {
            releasePublications(result);
            throw failure;
        }
    }

    static CompletableFuture<Void> releasePublications(Map<String, Publication> owned) {
        return CompletableFuture.allOf(owned.values().stream().map(publication -> publication.cartography().retire())
            .toArray(CompletableFuture[]::new));
    }
}
