package net.methanium.veiled.infrastructure.acoustic.compilation;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.concurrent.CancellationException;
import java.util.concurrent.RejectedExecutionException;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompilationException;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationPublicationMode;
import org.junit.jupiter.api.Test;

class MapCompilationResultTest {
    @Test void onlyClassifiedNavigationFailuresAreOptional() throws Exception {
        MapCompilationResult.StagedNavigationCompiler unreachable = () -> { throw new NavigationCompilationException("Unreachable house"); };
        var optional = MapCompilationResult.compileNavigation(NavigationPublicationMode.OPTIONAL, unreachable);
        assertEquals("Unreachable house", optional.optionalFailure().orElseThrow());
        assertThrows(NavigationCompilationException.class,
            () -> MapCompilationResult.compileNavigation(NavigationPublicationMode.REQUIRED, unreachable));

        for (var failure : List.of(new CancellationException(), new RejectedExecutionException(), new IllegalStateException("snapshot missing")))
            assertSame(failure, assertThrows(failure.getClass(),
                () -> MapCompilationResult.compileNavigation(NavigationPublicationMode.OPTIONAL, () -> { throw failure; })));
        assertFalse(MapCompilationResult.compileNavigation(NavigationPublicationMode.DISABLED,
            () -> fail("Disabled compiler ran")).present());
    }
}
