package net.methanium.veiled.client.navigation;

import java.nio.file.Path;
import java.util.List;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ClientNavigationCacheTest {
    @Test void warmLoadsReuseThePreparedGraphAndItsIndex(@TempDir Path directory) throws Exception {
        var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
            List.of(new NavigationNode(0, Vec3.ZERO)), List.of(List.of()), List.of());
        byte[] bytes = NavigationArtifactCodec.encode(graph);
        String hash = NavigationArtifactCodec.hash(bytes);
        var cache = new ClientNavigationCache(directory);
        var stored = cache.store(hash, bytes);
        assertSame(stored, cache.load(hash));
        var fromDisk = new ClientNavigationCache(directory).load(hash);
        assertEquals(graph, fromDisk.graph());
        assertEquals(0, fromDisk.spatialIndex().nearest(fromDisk.graph(), Vec3.ZERO, NavigationObstacles.EMPTY));
    }
}
