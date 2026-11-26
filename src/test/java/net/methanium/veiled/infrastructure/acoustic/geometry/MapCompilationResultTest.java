package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.infrastructure.acoustic.compilation.MapCompilationResult;

import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class MapCompilationResultTest {
    @Test void onlyClassifiedNavigationFailuresAreOptional() {
        var topology = AcousticTestGrid.topology(new AcousticGrid(0, 0, 0, 0, 0, 0));
        var optional = MapCompilationResult.compile(topology, NavigationPublicationMode.OPTIONAL,
            () -> { throw new NavigationCompilationException("Unreachable house"); });
        assertSame(topology, optional.topology()); assertEquals("Unreachable house", optional.optionalNavigationFailure().orElseThrow());
        assertThrows(NavigationCompilationException.class, () -> MapCompilationResult.compile(topology, NavigationPublicationMode.REQUIRED,
            () -> { throw new NavigationCompilationException("Unreachable house"); }));
        for (var failure : java.util.List.of(new java.util.concurrent.CancellationException(),
                new java.util.concurrent.RejectedExecutionException(), new IllegalStateException("snapshot missing")))
            assertSame(failure, assertThrows(failure.getClass(), () -> MapCompilationResult.compile(topology, NavigationPublicationMode.OPTIONAL,
                () -> { throw failure; })));
        assertSame(topology, MapCompilationResult.compile(topology, NavigationPublicationMode.DISABLED,
            () -> { fail("Disabled compiler ran"); return null; }).topology());
    }
}
