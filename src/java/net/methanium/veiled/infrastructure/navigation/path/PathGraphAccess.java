package net.methanium.veiled.infrastructure.navigation.path;

import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

public interface PathGraphAccess {
    boolean hasCatalogue();
    Asset<PathCatalogue> catalogue();
    Asset<List<CompiledPathPiece>> chunk(PathAssetKey key);

    default Asset<PathCatalogue> catalogue(Runnable checkpoint) {
        checkpoint.run();
        return catalogue();
    }

    default Asset<List<CompiledPathPiece>> chunk(PathAssetKey key, Runnable checkpoint) {
        checkpoint.run();
        return chunk(key);
    }

    default boolean pagedRoads() { return false; }
    default Asset<RoadIndex.Page> page(RoadAssetKey key) {
        throw new UnsupportedOperationException("Historical authored navigation has no road index pages");
    }

    default Asset<RoadIndex.Page> page(RoadAssetKey key, Runnable checkpoint) {
        checkpoint.run();
        return page(key);
    }

    sealed interface Asset<T> {
        final class Available<T> implements Asset<T>, AutoCloseable {
            private final T value;
            private final Runnable release;
            private final AtomicBoolean closed = new AtomicBoolean();

            public Available(T value) {
                this(value, () -> {});
            }

            public Available(T value, Runnable release) {
                this.value = Objects.requireNonNull(value);
                this.release = Objects.requireNonNull(release);
            }

            public T value() { return value; }

            @Override public void close() {
                if (closed.compareAndSet(false, true)) release.run();
            }
        }

        record Missing<T>() implements Asset<T> {}

        record Failed<T>(Throwable failure) implements Asset<T> {
            public Failed { Objects.requireNonNull(failure); }
        }
    }
}
