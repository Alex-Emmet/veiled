package net.methanium.veiled.map.publication;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.sql.SQLException;
import java.util.HexFormat;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.infrastructure.acoustic.storage.AcousticArtifactStore;
import net.methanium.veiled.infrastructure.world.storage.FileTreeOps;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.template.PublishedWorldSnapshot;
import net.methanium.veiled.infrastructure.world.template.WorldTemplateStore;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapDefinitionPublication;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;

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
            maximumJsonBytes, maximumCartographyBytes, true, true);
    }

    public static MapDefinition materializeMatch(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation) throws IOException {
        return materializeMatch(repository, manifest, mapId, metadata, worlds, scratch, cancellation, true);
    }

    public static MapDefinition materializeMatch(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, boolean resolveCartography)
            throws IOException {
        return materialize(repository, manifest, mapId, metadata, worlds, scratch, cancellation,
            MapDefinitionPublication.MAX_DOCUMENT_BYTES, Long.MAX_VALUE, false, resolveCartography);
    }

    private static MapDefinition materialize(PublicationRepository repository, Manifest manifest, String mapId,
            Path metadata, Path worlds, PackageScratch scratch, IoCancellation cancellation, int maximumJsonBytes,
            long maximumCartographyBytes, boolean requireNavigation, boolean resolveCartography) throws IOException {
        try {
            var definition = require(manifest, ArtifactKind.MAP_DEFINITION);
            var map = MapDefinitionPublication.materialize(repository, definition, mapId, metadata, scratch, cancellation,
                maximumJsonBytes, maximumCartographyBytes, resolveCartography);

            String template = map.worldTemplateId();
            long revision = map.artifactRevision();
            var templates = WorldTemplateStore.readOnly(worlds.resolve("templates"));
            Path editor = templates.revisionPath(template, revision);
            Path match = templates.matchVariants().revisionPath(template, revision);
            var snapshot = require(manifest, ArtifactKind.MATCH_TEMPLATE);
            if (!snapshot.blob().mediaKind().equals(PublishedWorldSnapshot.MEDIA_KIND)
                    || !snapshot.compatibility().equals(PublishedWorldSnapshot.compatibility(
                        template, revision, manifest.intent().worldSnapshot()))) {
                throw new IOException("Incompatible published world snapshot");
            }
            Files.createDirectories(editor.getParent());
            Files.createDirectories(match.getParent());
            var hash = PackageHashes.sha256Digest();
            try (var input = new DigestInputStream(repository.open(snapshot.blob()), hash)) {
                PublishedWorldSnapshot.read(input, editor, match, template, revision, scratch, cancellation);
            }
            checkDigest(hash, snapshot);

            var acoustics = AcousticArtifactStore.readOnly(worlds.resolve("acoustics"));
            copy(repository, require(manifest, ArtifactKind.ACOUSTIC), acoustics.path(template, revision),
                scratch, cancellation, Long.MAX_VALUE);
            if (requireNavigation || manifest.artifacts().containsKey(ArtifactKind.NAVIGATION)) {
                copy(repository, require(manifest, ArtifactKind.NAVIGATION), acoustics.navigationArtifacts().path(template, revision),
                    scratch, cancellation, Long.MAX_VALUE);
            }
            return map;
        } catch (SQLException | IllegalArgumentException failure) {
            throw new IOException("Could not materialize publication " + manifest.intent().id(), failure);
        }
    }

    private static Receipt require(Manifest manifest, ArtifactKind kind) throws IOException {
        var receipt = manifest.artifacts().get(kind);
        if (receipt == null) throw new IOException("Publication is missing " + kind);
        return receipt;
    }

    private static void copy(PublicationRepository repository, Receipt receipt, Path target, PackageScratch scratch,
            IoCancellation cancellation, long limit) throws IOException, SQLException {
        long expected = receipt.blob().byteLength();
        if (expected > limit) throw new IOException("Publication blob exceeds its output limit");
        Files.createDirectories(target.getParent());
        var hash = PackageHashes.sha256Digest();
        try (var input = new DigestInputStream(repository.open(receipt.blob()), hash);
                var output = scratch.open(target, expected)) {
            FileTreeOps.copyBytes(input, output, new byte[64 * 1024], cancellation);
        }
        if (Files.size(target) != expected) throw new IOException("Publication blob changed during materialization");
        checkDigest(hash, receipt);
    }

    private static void checkDigest(MessageDigest hash, Receipt receipt) throws IOException {
        if (!HexFormat.of().formatHex(hash.digest()).equals(receipt.blob().digest().hex())) {
            throw new IOException("Publication blob digest mismatch during materialization");
        }
    }
}
