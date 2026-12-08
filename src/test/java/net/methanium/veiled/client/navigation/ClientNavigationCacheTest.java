package net.methanium.veiled.client.navigation;

import java.nio.file.Path;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.HexFormat;
import java.util.Random;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.spatial.navigation.format.InvalidNavigationArtifactException;
import net.methanium.veiled.spatial.navigation.page.NavigationNode;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.PagedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.NavigationRoutingPolicy;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ClientNavigationCacheTest {
    @Test void pagedArtifactSurvivesReconnectAndRejectsCorruptedCache(@TempDir Path directory) throws Exception {
        var source = directory.resolve("map.bin");
        var key = ShardedNavigationPage.Key.nodes(NavigationPageId.containing(Vec3.ZERO), 0);
        var page = new ShardedNavigationPage.Nodes(key, List.of(
            new ShardedNavigationPage.Node(new NavigationNode(0, Vec3.ZERO), 0, 0)));
        Runnable checkpoint = () -> {};
        var physical = ShardedNavigationFile.write(source, sink -> {
            sink.append(page);
            var random = new Random(43);
            for (int x = 1; x <= 16; x++) {
                var nodes = new ArrayList<ShardedNavigationPage.Node>();
                for (int i = 0; i < ShardedNavigationPage.NODES_PER_SHARD; i++) {
                    var position = new Vec3(x * 4 + random.nextDouble(), random.nextDouble(), random.nextDouble());
                    nodes.add(new ShardedNavigationPage.Node(new NavigationNode(i, position), 0, 0));
                }
                sink.append(new ShardedNavigationPage.Nodes(ShardedNavigationPage.Key.nodes(NavigationPageId.at(x, 0, 0), 0), nodes));
            }
        }, checkpoint);
        var input = new NavigationValidationInput(List.of(new PositionRegion(0, 0, 0, 0, 0, .25)), PathNetworkDefinition.EMPTY);
        PagedNavigationFile.sealShardedPaths(source, physical, 13, input, ignored -> List.of(), checkpoint);

        var data = Files.readAllBytes(source);
        var hash = NavigationArtifactCodec.hash(data);
        var accounting = new NavigationAccounting();
        var storage = directory.resolve("cache");
        var cancellation = new IoCancellation();
        try (var artifact = PagedNavigationFile.open(source, checkpoint)) {
            byte[] header = artifact.header();
            int pageSize = NavigationTransferData.PRELOAD_PAGE_BYTES;
            assertTrue(data.length > pageSize);
            try (var cache = new ClientNavigationCache(storage, accounting, () -> 10L << 20);
                    var download = new ClientPagedDownload(cache, hash, header, data.length)) {
                assertTrue(download.admit(cancellation));
                for (int offset = 0; offset < data.length; offset += pageSize) {
                    int end = Math.min(offset + pageSize, data.length);
                    try (var bytes = NavigationBytes.copyOf(Arrays.copyOfRange(data, offset, end), accounting)) {
                        var preloaded = download.append(offset / pageSize, bytes, cancellation);
                        if (end < data.length) {
                            assertNull(preloaded);
                            assertNull(cache.loadPaged(hash, header, data.length, cancellation));
                        } else {
                            try (var read = preloaded.retain()) {
                                assertEquals(page, read.file().sharded().lookup(key, checkpoint).page());
                            } finally {
                                preloaded.retire().get(5, TimeUnit.SECONDS);
                            }
                        }
                    }
                }
            }
            try (var cache = new ClientNavigationCache(storage, accounting)) {
                var warm = cache.loadPaged(hash, header, data.length, cancellation);
                try (var read = warm.retain()) {
                    assertEquals(page, read.file().sharded().lookup(key, checkpoint).page());
                    var absence = ShardedNavigationPage.Key.nodes(NavigationPageId.at(-1, 0, 0), 0);
                    assertEquals(key, read.file().sharded().lookup(absence, checkpoint).successor());
                } finally {
                    warm.retire().get(5, TimeUnit.SECONDS);
                }
            }
            verifyClosedReaderRecovery(storage, accounting, hash, header, data.length, key, page);
            var cached = storage.resolve(hash + ".bin");
            data[data.length / 2] ^= 1;
            Files.write(cached, data);
            try (var cache = new ClientNavigationCache(storage, accounting)) {
                assertThrows(InvalidNavigationArtifactException.class, () -> cache.reopenPaged(hash, header, data.length, cancellation));
                assertTrue(Files.exists(cached));
                assertNull(cache.loadPaged(hash, header, data.length, cancellation));
                assertFalse(Files.exists(cached));
            }
        }
        assertEquals(new NavigationAccounting.Usage(0, 0, 0), accounting.usage());
    }

    private static void verifyClosedReaderRecovery(Path storage, NavigationAccounting accounting, String hash,
            byte[] header, int length, ShardedNavigationPage.Key key, ShardedNavigationPage page) throws Exception {
        var manifest = new NavigationManifestPayload(UUID.randomUUID(), 1, "minecraft:overworld", 13,
            hash, length, 0, HexFormat.of().formatHex(header));
        assertEquals(NavigationRoutingPolicy.LEGACY_PREFERRED, manifest.routingPolicy());
        try (var worker = new WorldIoExecutor(); var cache = new ClientNavigationCache(storage, accounting)) {
            var preload = new ClientPagedPreload(manifest, cache, accounting, worker, header);
            try {
                worker.submit(() -> null).workerFinished().get(5, TimeUnit.SECONDS);
                assertTrue(preload.tick(0));
                ClientNavigationReader initial;
                try (var read = preload.retainReader()) {
                    initial = read.owner();
                    read.file().close();
                    preload.readerFailed(read, new java.nio.channels.ClosedChannelException());
                    assertTrue(preload.tick(1));
                    assertFalse(preload.preloaded());
                    assertFalse(preload.tick(2));
                }

                long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
                int tick = 3;
                while (!preload.preloaded() && System.nanoTime() - deadline < 0) {
                    preload.tick(tick++);
                    Thread.sleep(5);
                }
                assertTrue(preload.preloaded());
                try (var read = preload.retainReader()) {
                    assertNotSame(initial, read.owner());
                    assertEquals(page, read.file().sharded().lookup(key, () -> {}).page());
                    read.file().close();
                    preload.readerFailed(read, new java.nio.channels.ClosedChannelException());
                    assertTrue(preload.tick(tick++));
                    assertFalse(preload.preloaded());
                }
                assertFalse(preload.tick(tick));
            } finally {
                preload.retire().get(5, TimeUnit.SECONDS);
            }
        }
    }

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

    @Test void busyLegacyPinIsDistinctFromMissingEntry(@TempDir Path directory) throws Exception {
        var sample = Sample.create();
        var lock = Files.createDirectories(directory.resolve("locks")).resolve(sample.hash() + ".lock");
        var accounting = new NavigationAccounting();
        try (var cache = new ClientNavigationCache(directory, accounting)) {
            assertNull(cache.load(sample.hash()));
            Files.write(directory.resolve(sample.hash() + ".bin"), sample.bytes());
            try (var channel = java.nio.channels.FileChannel.open(lock, java.nio.file.StandardOpenOption.WRITE);
                    var exclusive = channel.lock()) {
                var failure = assertThrows(NavigationCapacityException.class, () -> cache.load(sample.hash()));
                assertEquals(NavigationCapacityException.Reason.BUSY, failure.reason());
                assertNull(cache.loadPaged(sample.hash(), new byte[0], sample.bytes().length, new IoCancellation()));
            }
            try (var artifact = cache.load(sample.hash())) {
                assertEquals(sample.graph(), artifact.graph());
            }
        }
        assertEquals(0, accounting.usage().encodedBytes());
    }
}
