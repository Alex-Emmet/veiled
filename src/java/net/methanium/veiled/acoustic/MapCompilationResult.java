package net.methanium.veiled.acoustic;

import net.methanium.veiled.navigation.*;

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
