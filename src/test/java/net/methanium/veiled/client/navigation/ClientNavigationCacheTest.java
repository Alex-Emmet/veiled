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
        var sample = Sample.create();
        var admission = new NavigationAccounting();
        try (var cache = new ClientNavigationCache(directory, admission);
             var stored = cache.store(sample.hash(), NavigationBytes.copyOf(sample.bytes(), admission));
             var warm = cache.load(sample.hash());
             var disk = new ClientNavigationCache(directory, admission);
             var fromDisk = disk.load(sample.hash())) {
            assertSame(stored.prepared(), warm.prepared());
            assertEquals(sample.graph(), fromDisk.graph());
            assertEquals(0, fromDisk.prepared().spatialIndex().nearest(fromDisk.graph(), Vec3.ZERO, NavigationObstacles.EMPTY));
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), admission.usage());
    }
    @Test void independentLoadsLeaveDiskContentAndActiveLeasesIntact(@TempDir Path directory) throws Exception {
        var sample = Sample.create();
        var admission = new NavigationAccounting();
        var before = admission.usage();
        try (var cache = new ClientNavigationCache(directory, admission);
             var active = cache.store(sample.hash(), NavigationBytes.copyOf(sample.bytes(), admission));
             var other = new ClientNavigationCache(directory, admission)) {
            cache.close();
            assertEquals(sample.bytes().length, admission.usage().encodedBytes());
            try (var loaded = other.load(sample.hash())) {
                assertEquals(sample.graph(), loaded.graph());
                assertEquals(2L * sample.bytes().length, admission.usage().encodedBytes());
            }
            assertTrue(java.nio.file.Files.isRegularFile(directory.resolve(sample.hash() + ".bin")));
            assertEquals(sample.graph(), active.graph());
        }
        assertEquals(before, admission.usage());
        try (var cache = new ClientNavigationCache(directory, admission); var reloaded = cache.load(sample.hash())) {
            assertEquals(sample.graph(), reloaded.graph());
        }
        assertEquals(before, admission.usage());
    }
    @Test void staleAndUndeliveredDecodeCompletionsCloseTheirLeases(@TempDir Path directory) throws Exception {
        var sample = Sample.create();
        var admission = new NavigationAccounting();
        var completions = new NavigationGraphReceiver.DecodeCompletions();
        long staleGeneration = completions.generation();
        try (var cache = new ClientNavigationCache(directory, admission)) {
            var queued = cache.store(sample.hash(), NavigationBytes.copyOf(sample.bytes(), admission));
            var stale = queued.retain();
            completions.publish(new NavigationGraphReceiver.DecodeCompletion(staleGeneration, null, null, null, queued, null, true));
            completions.invalidate();
            completions.publish(new NavigationGraphReceiver.DecodeCompletion(staleGeneration, null, null, null, stale, null, true));

            var undelivered = cache.load(sample.hash());
            completions.publish(new NavigationGraphReceiver.DecodeCompletion(completions.generation(), null, null, null, undelivered, null, true));
            completions.stop();
            assertNull(completions.poll());
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), admission.usage());
    }
    private record Sample(NavigationGraph graph, byte[] bytes, String hash) {
        static Sample create() throws java.io.IOException {
            var graph = new NavigationGraph(1, NavigationGraph.STANDARD_PLAYER,
                List.of(new NavigationNode(0, Vec3.ZERO)), List.of(List.of()), List.of());
            byte[] bytes = NavigationArtifactCodec.encode(graph);
            return new Sample(graph, bytes, NavigationArtifactCodec.hash(bytes));
        }
    }
}
