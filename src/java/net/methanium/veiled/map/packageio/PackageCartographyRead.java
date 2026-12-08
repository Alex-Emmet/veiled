package net.methanium.veiled.map.packageio;

import java.io.IOException;
import java.nio.file.Path;
import java.util.concurrent.CompletableFuture;
import java.util.function.Consumer;
import com.google.gson.JsonObject;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.map.cartography.model.CartographyReadLease;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.persistence.MapStore;

final class PackageCartographyRead {
    @FunctionalInterface
    interface Opener {
        MapStore.OpenedSource open(JsonObject json, String mapId, boolean installed, Path directory,
            Consumer<CompletableFuture<Void>> failedOpenRelease) throws IOException;
    }

    @FunctionalInterface
    interface Validation<T> {
        T run() throws IOException;
    }

    private final Opener opener;
    private MapStore.OpenedSource source;
    private CompletableFuture<Void> failedOpenRelease;

    PackageCartographyRead() {
        this(MapStore::openSource);
    }

    PackageCartographyRead(Opener opener) {
        this.opener = opener;
    }

    MapDefinition open(JsonObject json, String mapId, Path directory) throws IOException {
        source = opener.open(json, mapId, true, directory, release -> failedOpenRelease = release);
        return source.definition();
    }

    CartographyReadLease cartography() {
        return source.cartography();
    }

    <T> T validateAndRelease(Validation<T> validate, Consumer<CompletableFuture<Void>> retainCleanup) throws IOException {
        T result;
        try {
            result = validate.run();
        } catch (IOException | RuntimeException | Error failure) {
            releaseAfterFailure(retainCleanup, failure);
            throw failure;
        }
        release(retainCleanup);
        return result;
    }

    void releaseAfterFailure(Consumer<CompletableFuture<Void>> retainCleanup, Throwable failure) {
        try {
            release(retainCleanup);
        } catch (IOException | RuntimeException cleanup) {
            if (cleanup != failure) failure.addSuppressed(cleanup);
        }
    }

    private void release(Consumer<CompletableFuture<Void>> retainCleanup) throws IOException {
        if (failedOpenRelease != null) {
            retainCleanup.accept(failedOpenRelease);
            return;
        }
        if (source == null) return;

        var settled = source.cartography().retireAndAwaitBackingRelease();
        try {
            ResourceCleanup.awaitIoRelease(source.firstReleaseAttempt());
            ResourceCleanup.awaitIoRelease(settled);
        } catch (IOException | RuntimeException | Error failure) {
            retainCleanup.accept(settled);
            throw failure;
        }
    }
}
