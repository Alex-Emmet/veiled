package net.methanium.veiled.relay;

import java.io.IOException;
import java.util.Objects;

final class CatalogueActiveGeneration implements AutoCloseable {
    @FunctionalInterface
    interface Loader { CatalogueSnapshot load(String identity) throws IOException; }

    private record Active(String identity, CatalogueSnapshot snapshot, CatalogueGenerationLease lease) { }

    record Reader(CatalogueSnapshot snapshot, CatalogueGenerationLease lease) implements AutoCloseable {
        @Override public void close() throws IOException {
            if (lease != null) lease.close();
        }
    }

    private volatile Active selected;

    String identity() {
        var current = selected;
        return current == null ? null : current.identity();
    }

    boolean ready() { return selected != null; }

    boolean current(CatalogueSnapshot snapshot) {
        var current = selected;
        return current != null && snapshot == current.snapshot();
    }

    synchronized Reader retain() {
        var current = selected;
        if (current == null) return new Reader(null, null);
        var lease = current.lease();
        return new Reader(current.snapshot(), lease == null ? null : lease.retain());
    }

    boolean reload(CatalogueStore store, Loader loader) throws IOException {
        String identity = store.activationId();
        var previous = selected;
        if (previous != null) {
            if (Objects.equals(previous.identity(), identity)) return true;
            if (identity == null) throw new IOException("Active catalogue pointer disappeared");
        }

        try (var candidate = identity == null ? null : store.leaseGeneration(identity)) {
            if (!Objects.equals(identity, store.activationId())) return false;
            var snapshot = loader.load(identity);
            Active displaced = null;
            try (var publisher = store.readPublisherLock()) {
                if (!Objects.equals(identity, store.activationId())) return false;
                displaced = swap(new Active(identity, snapshot, candidate == null ? null : candidate.retain()));
                return true;
            } catch (CatalogueFileLock.Busy busy) {
                return false;
            } finally {
                release(displaced);
            }
        }
    }

    private synchronized Active swap(Active next) {
        var previous = selected;
        selected = next;
        return previous;
    }

    private static void release(Active previous) throws IOException {
        if (previous != null && previous.lease() != null) previous.lease().close();
    }

    @Override public void close() throws IOException { release(swap(null)); }
}
