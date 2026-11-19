package net.methanium.veiled.infrastructure.acoustic.compilation;

import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;

/** Shared capture, independent compiler results. Only classified graph failures are optional. */
public record MapCompilationResult(AcousticTopology acoustics, NavigationGraphCompiler.Compilation navigation,
        String optionalNavigationFailure) {
    public static MapCompilationResult compile(AcousticTopology acoustics, NavigationPublicationMode mode,
            java.util.function.Supplier<NavigationGraphCompiler.Compilation> compiler) {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
        if (mode == NavigationPublicationMode.DISABLED) return new MapCompilationResult(acoustics, null, null);
        try { return new MapCompilationResult(acoustics, compiler.get(), null); }
        catch (NavigationCompilationException | net.methanium.veiled.map.validation.MapCompilationException failure) {
            if (mode == NavigationPublicationMode.REQUIRED) throw failure;
            return new MapCompilationResult(acoustics, null, failure.getMessage());
        }
    }
    public AcousticTopology topology() { return navigation == null ? acoustics : acoustics.withNavigation(navigation.graph()); }
}
