package net.methanium.veiled.hosting.transport;

import java.util.*;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class OwnedResourcesTest {
    @Test void cancellationClosesLateResourcesAndAttemptsEveryCleanup() {
        var resources=new OwnedResources(); var closed=new ArrayList<Integer>();
        resources.own(() -> closed.add(1));
        resources.own(() -> { closed.add(2); throw new java.io.IOException("failure"); });
        resources.own(() -> closed.add(3));
        assertThrows(RuntimeException.class,resources::close);
        assertEquals(List.of(3,2,1),closed);
        resources.close();
        assertThrows(IllegalStateException.class,() -> resources.own(() -> closed.add(4)));
        assertEquals(List.of(3,2,1,4),closed);
    }
}
