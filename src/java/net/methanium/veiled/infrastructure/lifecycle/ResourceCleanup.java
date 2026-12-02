package net.methanium.veiled.infrastructure.lifecycle;

import java.io.Closeable;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;

public final class ResourceCleanup {
    private ResourceCleanup() {}

    public static void closeAfterFailure(AutoCloseable resource, Throwable failure) {
        try { resource.close(); }
        catch (Exception | LinkageError cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
    }

    public static void closeAndDelete(Closeable resource, Path path) throws IOException {
        try {
            resource.close();
        } catch (IOException failure) {
            closeAfterFailure(() -> Files.deleteIfExists(path), failure);
            throw failure;
        }
        Files.deleteIfExists(path);
    }
}
