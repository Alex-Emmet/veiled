package net.methanium.veiled.client.session;

import java.util.LinkedHashMap;
import java.util.Objects;
import java.util.function.BiConsumer;

public final class ClientCleanupScope implements AutoCloseable {
    private final LinkedHashMap<String, Runnable> cleanup = new LinkedHashMap<>();
    private final Runnable checkThread;
    private final BiConsumer<String, Throwable> report;
    private boolean closed;

    public ClientCleanupScope(Runnable checkThread, BiConsumer<String, Throwable> report) {
        this.checkThread = Objects.requireNonNull(checkThread);
        this.report = Objects.requireNonNull(report);
    }

    public boolean active() {
        checkThread.run();
        return !closed;
    }

    public void own(String owner, Runnable action) {
        checkThread.run();
        if (closed || cleanup.putIfAbsent(Objects.requireNonNull(owner), Objects.requireNonNull(action)) != null) {
            throw new IllegalStateException("Invalid cleanup registration: " + owner);
        }
    }

    @Override
    public void close() {
        checkThread.run();
        if (closed) return;
        closed = true;
        for (var entry : cleanup.reversed().entrySet()) {
            try {
                entry.getValue().run();
            } catch (RuntimeException | LinkageError failure) {
                try {
                    report.accept(entry.getKey(), failure);
                } catch (RuntimeException | LinkageError ignored) { }
            }
        }
        cleanup.clear();
    }
}
