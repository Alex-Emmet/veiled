package net.methanium.veiled.infrastructure.lifecycle;

public final class ResourceCleanup {
    private ResourceCleanup() {}

    public static void closeAfterFailure(AutoCloseable resource, Throwable failure) {
        try { resource.close(); }
        catch (Exception | LinkageError cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
    }
}
