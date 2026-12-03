package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.CancellationException;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.debug.performance.NavigationCompilationStats;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.navigation.compilation.CapturedMapGeometry;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompilationException;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationGraphCompiler;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationCompileSource;
import net.methanium.veiled.infrastructure.navigation.storage.StagedNavigationArtifact;
import net.methanium.veiled.map.validation.MapCompilationException;
import net.methanium.veiled.map.validation.MapOpticalPaletteValidator;

public final class MapCompilationResult implements AutoCloseable {
    private final Optional<AcousticTopology> topology;
    private final NavigationProduct navigation;
    private MapOpticalPaletteValidator.Report opticalReport;
    private final net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal disposal;
    private java.util.function.Consumer<AutoCloseable> cleanupAdmission;

    public MapCompilationResult(AcousticTopology topology) {
        this(topology, NavigationProduct.absent());
    }

    public MapCompilationResult(AcousticTopology topology, NavigationGraph navigation) {
        this(topology, new NavigationProduct(Optional.of(navigation), Optional.empty(), Optional.empty(), Optional.empty()));
    }

    public MapCompilationResult(AcousticTopology topology, StagedNavigationArtifact navigation) {
        this(topology, new NavigationProduct(Optional.empty(), Optional.of(navigation), Optional.empty(), Optional.empty()));
    }

    MapCompilationResult(AcousticTopology topology, NavigationProduct navigation) {
        this(Optional.of(topology), navigation);
    }

    static MapCompilationResult reusingAcoustics(NavigationProduct navigation) {
        return new MapCompilationResult(Optional.empty(), navigation);
    }

    private MapCompilationResult(Optional<AcousticTopology> topology, NavigationProduct navigation) {
        this.topology = topology;
        this.navigation = navigation;
        var resources = new java.util.ArrayList<AutoCloseable>();
        topology.ifPresent(resources::add);
        navigation.staged().ifPresent(resources::add);
        disposal = new net.methanium.veiled.infrastructure.lifecycle.RetainedDisposal(resources);
    }

    MapCompilationResult cleanupAdmission(java.util.function.Consumer<AutoCloseable> admission) {
        cleanupAdmission = admission;
        return this;
    }

    record NavigationProduct(Optional<NavigationGraph> graph, Optional<StagedNavigationArtifact> staged,
            Optional<String> optionalFailure, Optional<NavigationCompilationStats> stats) {
        static NavigationProduct absent() {
            return new NavigationProduct(Optional.empty(), Optional.empty(), Optional.empty(), Optional.empty());
        }

        boolean present() { return graph.isPresent() || staged.isPresent(); }
    }

    @FunctionalInterface
    private interface NavigationCompiler<E extends Exception> {
        NavigationProduct compile() throws E;
    }

    @FunctionalInterface
    interface StagedNavigationCompiler {
        StagedNavigationArtifact compile() throws IOException;
    }

    public static MapCompilationResult compile(AcousticTopology acoustics, NavigationPublicationMode mode,
            Supplier<NavigationGraphCompiler.Compilation> compiler) {
        if (Thread.currentThread().isInterrupted()) throw new CancellationException();
        return new MapCompilationResult(acoustics, compileNavigation(mode, () -> {
            var compiled = compiler.get();
            return new NavigationProduct(Optional.of(compiled.graph()), Optional.empty(), Optional.empty(),
                Optional.of(compiled.stats()));
        }));
    }

    static MapCompilationResult compilePaged(AcousticTopology acoustics, NavigationPublicationMode mode,
            NavigationArtifactStore store, CapturedMapGeometry geometry, NavigationCompileSource source, Runnable checkpoint)
            throws IOException {
        checkpoint.run();
        return new MapCompilationResult(acoustics, compileStagedNavigation(mode, () -> store.prepare(geometry, source, checkpoint)));
    }

    static NavigationProduct compileStagedNavigation(NavigationPublicationMode mode, StagedNavigationCompiler compiler) throws IOException {
        return compileNavigation(mode, () -> new NavigationProduct(Optional.empty(),
            Optional.of(compiler.compile()), Optional.empty(), Optional.empty()));
    }

    private static <E extends Exception> NavigationProduct compileNavigation(NavigationPublicationMode mode,
            NavigationCompiler<E> compiler) throws E {
        if (mode == NavigationPublicationMode.DISABLED) return NavigationProduct.absent();
        try {
            return compiler.compile();
        } catch (NavigationCompilationException | MapCompilationException failure) {
            var optional = optionalNavigationFailure(mode, failure);
            if (optional == null) throw failure;
            return optional;
        }
    }

    static NavigationProduct optionalNavigationFailure(NavigationPublicationMode mode, Throwable failure) {
        if (mode != NavigationPublicationMode.OPTIONAL
                || !(failure instanceof NavigationCompilationException || failure instanceof MapCompilationException)) return null;
        return new NavigationProduct(Optional.empty(), Optional.empty(),
            Optional.of(Objects.toString(failure.getMessage(), failure.getClass().getSimpleName())), Optional.empty());
    }

    void opticalReport(MapOpticalPaletteValidator.Report report) {
        opticalReport = report;
    }

    public MapOpticalPaletteValidator.Report opticalReport() { return opticalReport; }

    public AcousticTopology topology() {
        return topology.orElseThrow(() -> new IllegalStateException("Publication reused the acoustic topology"));
    }
    public Optional<NavigationGraph> navigation() { return navigation.graph(); }
    public Optional<StagedNavigationArtifact> stagedNavigation() { return navigation.staged(); }
    Optional<NavigationCompilationStats> navigationStats() { return navigation.stats(); }
    public Optional<String> optionalNavigationFailure() { return navigation.optionalFailure(); }
    public boolean hasNavigationOutput() { return navigation.present(); }

    @Override
    public void close() throws IOException { disposal.close(); }

    public void discard() { discard(cleanupAdmission); }

    void discard(java.util.function.Consumer<AutoCloseable> admission) {
        try {
            if (disposal.transferTo(admission)) return;
        } catch (RuntimeException rejected) {
            Veiled.LOGGER.warn("Map compilation cleanup admission failed. Closing retained products", rejected);
        }
        try { close(); }
        catch (IOException failure) {
            disposal.retainAfterFailure(failure, admission);
            Veiled.LOGGER.warn("Could not remove uncommitted map compilation products", failure);
        }
    }
}
