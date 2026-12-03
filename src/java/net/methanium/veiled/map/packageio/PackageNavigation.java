package net.methanium.veiled.map.packageio;

import java.io.BufferedOutputStream;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.hosting.catalogue.archive.PackageLimits;
import net.methanium.veiled.hosting.catalogue.archive.PackageManifest;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationReceipt;
import net.methanium.veiled.infrastructure.navigation.storage.PinnedNavigationIdentity;
import net.methanium.veiled.infrastructure.navigation.storage.PublishedNavigationInput;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourcePackageImport;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.LegacyPathProjection;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.ArtifactKind;
import net.methanium.veiled.map.publication.PublicationRepository.Digest;
import net.methanium.veiled.map.publication.PublicationRepository.Manifest;
import net.methanium.veiled.map.publication.PublicationRepository.Receipt;
import net.methanium.veiled.map.publication.PublicationRepository.ValidatedArtifact;

public final class PackageNavigation {
    private static final String RECEIPT_FORMAT = "veiled-playable-navigation-receipt-v1";
    private static final String NAVIGATION_MEDIA = "application/vnd.veiled.navigation";
    private static final int RECEIPT_BYTES = 8_192;

    private record PortableReceipt(String format, PathSourcePackage.Manifest source, Digest worldSnapshot,
            Receipt navigation) {}

    private PackageNavigation() {}

    public static boolean stage(Path root, MapDefinition map, Manifest publication, Function<Revision, View> pin,
            PackageScratch scratch, PackageLimits limits, IoCancellation cancellation) throws IOException {
        var receipt = publication.artifacts().get(ArtifactKind.NAVIGATION);
        int format = receipt.compatibility().formatVersion();
        if (!PagedNavigationFile.stableDestinations(format)) {
            var legacy = NavigationValidationReceipt.publicationCompatibility(format, NavigationGraph.STANDARD_PLAYER,
                NavigationValidationInput.from(map));
            if (receipt.compatibility().equals(legacy)) return false;
        }
        if (pin == null) throw new IOException("Playable export requires the publication's pinned navigation source");

        var intent = publication.intent();
        var file = root.resolve(PackageManifest.PINNED_SOURCE_PATH);
        Files.createDirectories(file.getParent());
        PathSourcePackage.Manifest source;
        try (var view = pin.apply(intent.source());
                var output = new BufferedOutputStream(scratch.open(file, limits.maximumFileBytes()))) {
            source = PathSourcePackage.encode(output, view, PathSourcePackage.origin(view, intent.id()), cancellation);
        }
        var portable = new PortableReceipt(RECEIPT_FORMAT, source, intent.worldSnapshot(), receipt);
        scratch.write(root.resolve(PackageManifest.NAVIGATION_RECEIPT_PATH),
            StrictJson.GSON.toJson(portable).getBytes(StandardCharsets.UTF_8));
        return true;
    }

    public static PublishedNavigationInput validate(Path root, MapDefinition map, long navigationRevision, int format, String movement,
            NavigationArtifactStore store, IoCancellation cancellation) throws IOException {
        return validate(root, map, navigationRevision, format, movement, store, cancellation, null);
    }

    public static PublishedNavigationInput validate(Path root, MapDefinition map, int format, String movement,
            NavigationArtifactStore store, IoCancellation cancellation, UUID publication) throws IOException {
        return validate(root, map, map.artifactRevision(), format, movement, store, cancellation, publication);
    }

    private static PublishedNavigationInput validate(Path root, MapDefinition map, long navigationRevision, int format, String movement,
            NavigationArtifactStore store, IoCancellation cancellation, UUID publication) throws IOException {
        var receiptFile = root.resolve(PackageManifest.NAVIGATION_RECEIPT_PATH);
        byte[] receiptBytes = readReceipt(receiptFile);
        var portable = StrictJson.decode(StrictJson.parse(receiptBytes), PortableReceipt.class);
        var receipt = portable.navigation();
        var origin = portable.source().origin();
        if (publication != null && !publication.equals(origin.publicationOperation())) {
            throw new IOException("Portable navigation receipt belongs to a different publication");
        }
        int receiptFormat = receipt.compatibility().formatVersion();
        if (!RECEIPT_FORMAT.equals(portable.format()) || receiptFormat != format
                || !NAVIGATION_MEDIA.equals(receipt.blob().mediaKind())) {
            throw new IOException("Unsupported playable navigation receipt contract");
        }
        var result = PublicationReceiptBinding.digest(NavigationMetadata.compilationSemantics(format),
            Long.toString(navigationRevision));
        var rebound = PublicationReceiptBinding.receipt(origin.publicationOperation(), origin.revision(), portable.worldSnapshot(),
            ArtifactKind.NAVIGATION, new ValidatedArtifact(receipt.blob(), receipt.compatibility(), result));
        if (!rebound.equals(receipt)) throw new IOException("Playable navigation publication receipt binding differs");

        Path file = root.resolve(PackageManifest.PINNED_SOURCE_PATH);
        PinnedNavigationIdentity identity;
        try (var indexed = PathSourcePackageImport.openTemporary(file, cancellation);
                var view = indexed.pin()) {
            verifySource(indexed.manifest(), portable.source());
            LegacyPathProjection.requireDestinationMatches(view, map, cancellation::check);
            identity = PinnedNavigationIdentity.capture(view, map, format, cancellation::check);
            var compatibility = NavigationValidationReceipt.publicationCompatibility(format, movement, identity);
            if (!compatibility.equals(receipt.compatibility())) {
                throw new IOException("Playable navigation receipt differs from the pinned source");
            }
            var pinned = new PublishedNavigationInput(identity, (check, read) -> read.read(view), receipt);
            try (var opened = store.loadPublishedSource(map.worldTemplateId(), navigationRevision, pinned,
                    cancellation::check, null)) {
                if (!opened.metadata().movementProfile().equals(movement)) throw new IOException("Incompatible movement profile");
            }
        }
        return new PublishedNavigationInput(identity, (checkpoint, reader) -> {
            if (!Arrays.equals(readReceipt(receiptFile), receiptBytes)) {
                throw new IOException("Playable navigation receipt changed after validation");
            }
            var readCancellation = new IoCancellation(() -> {
                checkpoint.run();
                return false;
            });
            try (var indexed = PathSourcePackageImport.openTemporary(file, readCancellation)) {
                verifySource(indexed.manifest(), portable.source());
                try (var view = indexed.pin()) {
                    reader.read(view);
                }
            }
        }, receipt);
    }

    private static byte[] readReceipt(Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing playable navigation receipt");
        try (var input = Files.newInputStream(file, LinkOption.NOFOLLOW_LINKS)) {
            byte[] bytes = input.readNBytes(RECEIPT_BYTES + 1);
            if (bytes.length > RECEIPT_BYTES) throw new IOException("Playable navigation receipt exceeds its byte limit");
            return bytes;
        }
    }

    private static void verifySource(PathSourcePackage.Manifest actual, PathSourcePackage.Manifest expected) throws IOException {
        if (!actual.equals(expected)) throw new IOException("Playable navigation source differs from its receipt");
    }
}
