package net.methanium.veiled.infrastructure.navigation.path;

import java.util.List;
import java.util.Objects;

public interface PathGraphAccess {
    boolean hasCatalogue();
    Asset<PathCatalogue> catalogue();
    Asset<List<CompiledPathPiece>> chunk(PathAssetKey key);

    sealed interface Asset<T> {
        record Available<T>(T value) implements Asset<T> {
            public Available { Objects.requireNonNull(value); }
        }

        record Missing<T>() implements Asset<T> {}

        record Failed<T>(Throwable failure) implements Asset<T> {
            public Failed { Objects.requireNonNull(failure); }
        }
    }
}
