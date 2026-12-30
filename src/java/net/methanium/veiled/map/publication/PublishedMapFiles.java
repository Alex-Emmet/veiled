package net.methanium.veiled.map.publication;

import net.methanium.veiled.infrastructure.navigation.direction.DirectionFile;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;
import java.util.function.Consumer;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.acoustic.geometry.PagedAcousticFile;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.publication.PublicationProducts.ProductRef;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;

public final class PublishedMapFiles {
    private PublishedMapFiles() {}

    public static Manifest head(PublicationRepository repository, UUID mapId) throws IOException {
        try {
            var checked = repository.head(mapId).orElseThrow(() -> new IOException("Map has no immutable publication"));
            if (checked.unavailableReason().isPresent()) {
                throw new IOException("Publication " + checked.manifest().intent().id() + " is unavailable. "
                    + checked.unavailableReason().orElseThrow());
            }
            if (!checked.manifest().intent().source().mapId().equals(mapId)) {
                throw new IOException("Publication source map does not match the requested map");
            }
            return checked.manifest();
        } catch (SQLException failure) {
            throw new IOException("Could not read the committed publication", failure);
        }
    }

    // The caller owns the staging tree and cleans up a partial read.
    public static MapDefinition materialize(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, int maximumJsonBytes,
            long maximumCartographyBytes)
            throws IOException {
        return materialize(repository, manifest, mapId, metadata, worlds, scratch, cancellation,
            maximumJsonBytes, maximumCartographyBytes, true, true, false, null).definition();
    }

    public static MapDefinitionPublication.Materialized materializePackage(PublicationRepository repository, Manifest manifest,
            String mapId, Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, int maximumJsonBytes,
            long maximumCartographyBytes) throws IOException {
        return materialize(repository, manifest, mapId, metadata, worlds, scratch, cancellation,
            maximumJsonBytes, maximumCartographyBytes, true, false, true, null);
    }

    public static MapDefinition materializeMatch(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation) throws IOException {
        return materializeMatch(repository, manifest, mapId, metadata, worlds, scratch, cancellation, true);
    }

    public static MapDefinition materializeMatch(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, boolean resolveCartography)
            throws IOException {
        return materialize(repository, manifest, mapId, metadata, worlds, scratch, cancellation,
            MapDefinitionPublication.MAX_DOCUMENT_BYTES, Long.MAX_VALUE, false, resolveCartography, false, null).definition();
    }

    // The staging owner receives the lease before validation that can fail.
    public static MapDefinitionPublication.Materialized materializeMatchWithProducts(PublicationRepository repository, Manifest manifest,
            String mapId, Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation,
            Consumer<CartographyReadLease> ownCartography) throws IOException {
        return materialize(repository, manifest, mapId, metadata, worlds, scratch, cancellation,
            MapDefinitionPublication.MAX_DOCUMENT_BYTES, Long.MAX_VALUE, false, true, true, ownCartography);
    }

    private static MapDefinitionPublication.Materialized materialize(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, int maximumJsonBytes,
            long maximumCartographyBytes, boolean requireNavigation, boolean resolveCartography, boolean allowMixedRevisions,
            Consumer<CartographyReadLease> ownCartography) throws IOException {
        try {
            var materialized = MapDefinitionPublication.materialize(repository, manifest, mapId, metadata, scratch, cancellation,
                maximumJsonBytes, maximumCartographyBytes, resolveCartography, ownCartography);
            var products = materialized.products();
            if (!allowMixedRevisions) products.requireSharedRevision(materialized.definition());
            var world = products.require(ArtifactKind.MATCH_TEMPLATE);
            var acoustic = products.require(ArtifactKind.ACOUSTIC);
            var navigation = requireNavigation ? products.require(ArtifactKind.NAVIGATION) : products.find(ArtifactKind.NAVIGATION);
            var snapshot = world.receipt();
            var templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
            Path editor = templates.revisionPath(world.encodedTemplateId(), world.encodedRevision());
            Path match = templates.matchVariants().revisionPath(world.encodedTemplateId(), world.encodedRevision());
            boolean sealedEditor = snapshot.compatibility().equals(PublishedWorldSnapshot.sealedCompatibility(
                world.encodedTemplateId(), world.encodedRevision(), manifest.intent().worldSnapshot()));
            if (!snapshot.blob().mediaKind().equals(PublishedWorldSnapshot.MEDIA_KIND)
                    || !sealedEditor && !snapshot.compatibility().equals(PublishedWorldSnapshot.compatibility(
                        world.encodedTemplateId(), world.encodedRevision(), manifest.intent().worldSnapshot()))) {
                throw new IOException("Incompatible published world snapshot");
            }
            Files.createDirectories(editor.getParent());
            Files.createDirectories(match.getParent());
            var hash = PackageHashes.sha256Digest();
            try (var input = new DigestInputStream(repository.open(snapshot.blob()), hash)) {
                PublishedWorldSnapshot.read(input, editor, match, world.encodedTemplateId(), world.encodedRevision(),
                    scratch, cancellation);
            }
            checkDigest(hash, world);
            if (sealedEditor) {
                PublishedWorldSnapshot.requireSealedEditor(editor, world.encodedTemplateId(), world.encodedRevision(),
                    snapshot.validationResult(), cancellation);
            }

            var acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
            Path acousticPath = acoustics.path(acoustic.encodedTemplateId(), acoustic.encodedRevision());
            copy(repository, acoustic, acousticPath, scratch, cancellation);
            int acousticFormat = acoustic.receipt().compatibility().formatVersion();
            if (AcousticArtifactStore.format(acousticPath) != acousticFormat) {
                throw new IOException("Acoustic format differs from the publication receipt");
            }
            if (acousticFormat == PagedAcousticFile.FORMAT_VERSION) {
                PagedAcousticFile.requireEncodedIdentity(acousticPath, acoustic.encodedTemplateId(), acoustic.encodedRevision());
            } else if (acoustic.encodedRevision() != materialized.definition().artifactRevision()) {
                throw new IOException("Acoustic format does not encode a distinct publication product revision");
            }

            if (navigation != null) {
                Path navigationPath = acoustics.navigationArtifacts().path(navigation.encodedTemplateId(), navigation.encodedRevision());
                copy(repository, navigation, navigationPath, scratch, cancellation);
                NavigationArtifactStore.requireEncodedRevision(navigationPath, navigation.encodedRevision());
                if (navigation.receipt().compatibility().formatVersion() != DirectionFile.FORMAT_VERSION)
                    throw new IOException("Navigation format differs from the publication receipt");
            }
            return materialized;
        } catch (SQLException | IllegalArgumentException failure) {
            throw new IOException("Could not materialize publication " + manifest.intent().id(), failure);
        }
    }

    private static void copy(PublicationRepository repository, ProductRef product, Path target, PackageScratch scratch,
            IoCancellation cancellation) throws IOException, SQLException {
        var blob = product.receipt().blob();
        long expected = blob.byteLength();
        Files.createDirectories(target.getParent());
        var hash = PackageHashes.sha256Digest();
        try (var input = new DigestInputStream(repository.open(blob), hash);
                var output = scratch.open(target, expected)) {
            FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
        }
        if (Files.size(target) != expected) throw new IOException("Publication blob length mismatch for " + product.kind());
        checkDigest(hash, product);
    }

    private static void checkDigest(MessageDigest hash, ProductRef product) throws IOException {
        if (!HexFormat.of().formatHex(hash.digest()).equals(product.receipt().blob().digest().hex())) {
            throw new IOException("Publication blob digest mismatch for " + product.kind());
        }
    }
}
