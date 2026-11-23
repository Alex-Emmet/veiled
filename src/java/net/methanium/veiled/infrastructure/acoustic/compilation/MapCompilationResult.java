package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import java.io.IOException;

/** Shared capture, independent compiler results. Only classified graph failures are optional. */
public record MapCompilationResult(AcousticTopology acoustics, NavigationGraphCompiler.Compilation navigation,
        String optionalNavigationFailure) {
    @FunctionalInterface
    private interface Compiler<E extends Exception> {
        MapCompilationResult compile() throws E;
    }

    public static MapCompilationResult compile(AcousticTopology acoustics, NavigationPublicationMode mode,
            java.util.function.Supplier<NavigationGraphCompiler.Compilation> compiler) {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
        return compileResult(acoustics, mode, () -> new MapCompilationResult(acoustics, compiler.get(), null));
    }

    static MapCompilationResult compilePaged(AcousticTopology acoustics, NavigationPublicationMode mode,
            NavigationArtifactStore store, CapturedMapGeometry geometry, Runnable checkpoint) throws IOException {
        checkpoint.run();
        return compileResult(acoustics, mode, () -> {
            var artifact = store.prepare(geometry, checkpoint);
            return new MapCompilationResult(acoustics.withStagedNavigation(artifact), null, null);
        });
    }

    private static <E extends Exception> MapCompilationResult compileResult(AcousticTopology acoustics,
            NavigationPublicationMode mode, Compiler<E> compiler) throws E {
        if (mode == NavigationPublicationMode.DISABLED) return new MapCompilationResult(acoustics, null, null);
        try {
            return compiler.compile();
        } catch (NavigationCompilationException | net.methanium.veiled.map.validation.MapCompilationException failure) {
            if (mode == NavigationPublicationMode.REQUIRED) throw failure;
            return new MapCompilationResult(acoustics, null, failure.getMessage());
        }
    }

    public AcousticTopology topology() { return navigation == null ? acoustics : acoustics.withNavigation(navigation.graph()); }
}
