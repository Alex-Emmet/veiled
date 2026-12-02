package net.methanium.veiled.infrastructure.lifecycle;

import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collection;
import java.util.function.Consumer;

public final class RetainedDisposal extends IOException implements AutoCloseable {
    private final ArrayDeque<AutoCloseable> pending;
    private boolean transferred;

    public RetainedDisposal(Collection<? extends AutoCloseable> resources) {
        super("Resource disposal remains pending");
        pending = new ArrayDeque<>(resources);
    }

    @Override public synchronized void close() throws IOException {
        IOException failure = null;
        int attempts = pending.size();
        while (attempts-- > 0) {
            var resource = pending.getFirst();
            try {
                resource.close();
                pending.removeFirst();
            } catch (Exception | LinkageError problem) {
                pending.addLast(pending.removeFirst());
                var checked = problem instanceof IOException io ? io : new IOException("Resource disposal failed", problem);
                if (failure == null) failure = checked;
                else if (failure != checked) failure.addSuppressed(checked);
            }
        }
        if (failure != null) throw failure;
    }

    public synchronized boolean complete() { return pending.isEmpty(); }

    /** A successful admission transfers the remaining resources without closing them on the caller. */
    public synchronized boolean transferTo(Consumer<AutoCloseable> admission) {
        if (complete() || transferred) return true;
        if (admission == null) return false;
        admission.accept(this);
        transferred = true;
        return true;
    }

    public synchronized void retainAfterFailure(Throwable failure, Consumer<AutoCloseable> admission) {
        if (complete() || transferred) return;
        try {
            if (transferTo(admission)) return;
        } catch (RuntimeException rejected) {
            if (rejected != failure) failure.addSuppressed(rejected);
        }
        failure.addSuppressed(this);
    }
}
