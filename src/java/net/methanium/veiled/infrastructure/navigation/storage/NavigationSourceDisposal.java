package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.Closeable;
import java.io.IOException;

public final class NavigationSourceDisposal implements Closeable {
    private AutoCloseable file;
    private AutoCloseable pin;

    public NavigationSourceDisposal(AutoCloseable file, AutoCloseable pin) {
        this.file = file;
        this.pin = pin;
    }

    @Override public synchronized void close() throws IOException {
        closePart(file);
        file = null;
        closePart(pin);
        pin = null;
    }

    private static void closePart(AutoCloseable resource) throws IOException {
        if (resource == null) return;
        try {
            resource.close();
        } catch (IOException | RuntimeException failure) {
            throw failure;
        } catch (Exception failure) {
            throw new IOException("Navigation source release failed", failure);
        }
    }
}
