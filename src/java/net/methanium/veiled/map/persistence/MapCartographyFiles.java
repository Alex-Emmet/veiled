package net.methanium.veiled.map.persistence;

import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.network.codec.cartography.CartographyArchive;

public final class MapCartographyFiles {
    private MapCartographyFiles() {}

    public static CartographyArchiveRef reference(JsonObject metadata) throws IOException {
        return CartographyArchiveRef.read(metadata);
    }

    public static JsonObject metadata(MapDefinition map, CartographyArchiveRef reference) {
        var json = MapJson.create().toJsonTree(map.withCartography(null)).getAsJsonObject();
        if (reference != null) {
            json.addProperty("schemaVersion", MapDefinition.CARTOGRAPHY_ARCHIVE_SCHEMA);
            json.add(CartographyArchiveRef.FIELD, StrictJson.GSON.toJsonTree(reference));
        }
        return json;
    }

    static CartographyArchiveRef install(MapDefinition map, Path directory) throws IOException {
        if (!map.hasCartography()) return null;
        var archives = directory.resolve("cartography");
        DurableFiles.createDirectories(archives);
        var temporary = Files.createTempFile(archives, ".cartography-", ".tmp");
        try {
            CartographyArchive.write(temporary, map.cartography());
            var reference = inspect(temporary);
            var target = reference.path(directory);
            if (Files.exists(target, LinkOption.NOFOLLOW_LINKS)) verify(reference, target);
            else DurableFiles.replace(temporary, target);
            return reference;
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    public static CartographyArchiveRef inspect(Path file) throws IOException {
        return new CartographyArchiveRef(CartographyArchiveRef.encodedFormat(file), Files.size(file), PackageHashes.sha256(file));
    }

    static void verify(CartographyArchiveRef reference, Path file) throws IOException {
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS) || Files.size(file) != reference.bytes()
                || !PackageHashes.sha256(file).equals(reference.sha256())) {
            throw new IOException("Missing or corrupt map cartography archive " + reference.sha256());
        }
        reference.verifyFormat(file);
    }

    static MapDefinition resolve(MapDefinition metadata, CartographyArchiveRef reference, Path directory) throws IOException {
        return reference == null ? metadata : metadata.withCartography(CartographyArchive.read(archivePath(reference, directory), reference));
    }

    static CartographyReadLease open(MapDefinition metadata, CartographyArchiveRef reference, Path directory) throws IOException {
        if (reference == null) return CartographyReadLease.resident(metadata.cartography());
        var opened = CartographyArchive.openVerified(archivePath(reference, directory), reference);
        return own(metadata.id(), opened);
    }

    static MapStore.OpenedSource openSource(MapDefinition metadata, CartographyArchiveRef reference, Path directory,
            java.util.function.Consumer<java.util.concurrent.CompletableFuture<Void>> failedOpenRelease) throws IOException {
        if (reference == null) return new MapStore.OpenedSource(metadata, CartographyReadLease.resident(metadata.cartography()),
            java.util.concurrent.CompletableFuture.completedFuture(null));

        var opened = CartographyArchive.openVerified(archivePath(reference, directory), reference, failedOpenRelease);
        var firstRelease = new java.util.concurrent.CompletableFuture<Void>();
        var cartography = CartographyReadLease.owned(opened.document(), () -> {
            var drain = net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
                "map cartography " + metadata.id(), java.util.concurrent.CompletableFuture.completedFuture(null), opened);
            drain.firstAttempt().whenComplete((ignored, failure) -> {
                if (failure == null) firstRelease.complete(null);
                else firstRelease.completeExceptionally(failure);
            });
            return drain.settled();
        });
        return new MapStore.OpenedSource(metadata, cartography, firstRelease);
    }

    static CartographyReadLease own(String mapId, CartographyArchive.Opened opened) {
        return CartographyReadLease.owned(opened.document(),
            () -> CartographyReadLease.retireBacking("map cartography " + mapId, opened));
    }

    private static Path archivePath(CartographyArchiveRef reference, Path directory) throws IOException {
        Path file = reference.path(directory);
        if (!Files.isRegularFile(file, LinkOption.NOFOLLOW_LINKS)) throw new IOException("Missing map cartography archive");
        return file;
    }
}
