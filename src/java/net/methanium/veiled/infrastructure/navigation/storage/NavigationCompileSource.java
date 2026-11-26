package net.methanium.veiled.infrastructure.navigation.storage;

import java.io.IOException;
import java.util.Objects;
import java.util.function.Supplier;
import net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;

public record NavigationCompileSource(Revision revision, Supplier<View> pin, boolean legacyIdentity, boolean hasAuthoredIntent) {
    public NavigationCompileSource(Revision revision, Supplier<View> pin, boolean legacyIdentity) {
        this(revision, pin, legacyIdentity, false);
    }

    public NavigationCompileSource {
        Objects.requireNonNull(revision);
        Objects.requireNonNull(pin);
    }

    View open() throws IOException {
        var source = pin.get();
        if (revision.equals(source.revision())) return source;

        var failure = new IOException("Navigation source pin differs from captured revision " + revision);
        ResourceCleanup.closeAfterFailure(source, failure);
        throw failure;
    }
}
