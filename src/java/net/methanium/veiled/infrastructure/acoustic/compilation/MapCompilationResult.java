package net.methanium.veiled.infrastructure.acoustic.compilation;

import java.io.IOException;
import java.util.Objects;
import java.util.Optional;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticTopology;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompilationException;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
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

    public MapCompilationResult(AcousticTopology topology, StagedNavigationArtifact navigation) {
        this(topology, new NavigationProduct(Optional.of(navigation), Optional.empty()));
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

    record NavigationProduct(Optional<StagedNavigationArtifact> staged, Optional<String> optionalFailure) {
        static NavigationProduct absent() { return new NavigationProduct(Optional.empty(), Optional.empty()); }

        boolean present() { return staged.isPresent(); }
    }

    @FunctionalInterface
    interface StagedNavigationCompiler {
        StagedNavigationArtifact compile() throws IOException;
    }

    static NavigationProduct compileNavigation(NavigationPublicationMode mode, StagedNavigationCompiler compiler) throws IOException {
        if (mode == NavigationPublicationMode.DISABLED) return NavigationProduct.absent();
        try {
            return new NavigationProduct(Optional.of(compiler.compile()), Optional.empty());
        } catch (NavigationCompilationException | MapCompilationException failure) {
            var optional = optionalNavigationFailure(mode, failure);
            if (optional == null) throw failure;
            return optional;
        }
    }

    static NavigationProduct optionalNavigationFailure(NavigationPublicationMode mode, Throwable failure) {
        if (mode != NavigationPublicationMode.OPTIONAL
                || !(failure instanceof NavigationCompilationException || failure instanceof MapCompilationException)) return null;
        return new NavigationProduct(Optional.empty(),
            Optional.of(Objects.toString(failure.getMessage(), failure.getClass().getSimpleName())));
    }

    void opticalReport(MapOpticalPaletteValidator.Report report) {
        opticalReport = report;
    }

    public MapOpticalPaletteValidator.Report opticalReport() { return opticalReport; }

    public AcousticTopology topology() {
        return topology.orElseThrow(() -> new IllegalStateException("Publication reused the acoustic topology"));
    }
    public Optional<StagedNavigationArtifact> stagedNavigation() { return navigation.staged(); }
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
