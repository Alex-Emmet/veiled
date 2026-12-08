package net.methanium.veiled.infrastructure.navigation.storage;

import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class NavigationDecodeLimitsTest {
    @Test void exactLimitIsAcceptedAndOverflowIsRejectedBeforeAddition() throws Exception {
        assertEquals(Long.MAX_VALUE, NavigationArtifactCodec.addWithin(Long.MAX_VALUE - 1, 1, Long.MAX_VALUE, "work"));
        assertThrows(InvalidNavigationArtifactException.class, () ->
            NavigationArtifactCodec.addWithin(Long.MAX_VALUE, 1, Long.MAX_VALUE, "work"));
        assertThrows(InvalidNavigationArtifactException.class, () ->
            NavigationArtifactCodec.addWithin(1, -1, Long.MAX_VALUE, "work"));
    }
}
