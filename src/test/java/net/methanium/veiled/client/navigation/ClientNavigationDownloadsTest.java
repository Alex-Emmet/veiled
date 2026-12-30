package net.methanium.veiled.client.navigation;

import static org.junit.jupiter.api.Assertions.*;

import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.config.model.GameConfigs;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import net.methanium.veiled.infrastructure.acoustic.geometry.AcousticClassifierTest;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable;
import net.methanium.veiled.infrastructure.navigation.direction.PieceBytes;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactStore;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationFixtures;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationReadFixtures;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFailurePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.minecraft.world.phys.Vec3;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class ClientNavigationDownloadsTest {
    private static final Vec3 HERE = new Vec3(0, 64, 0);

    @TempDir Path directory;
    private final List<NavigationPieceAddress> requests = new ArrayList<>();
    private final WorldIoExecutor worker = new WorldIoExecutor("test-navigation", 64);
    private NavigationReadFixtures.Served served;

    @BeforeAll static void bootstrap() { AcousticClassifierTest.loadActualClassificationTags(); }

    @BeforeEach void publish() throws Exception {
        var spawn = new PositionRegion(0, 64, 0, 0, 0, 1);
        var map = new MapDefinition(MapDefinition.CURRENT_SCHEMA, "village", "Village", "village", new CircularPlayArea(0, 0, 80), spawn,
            List.of(new PlayerSlot(new PositionRegion(20.5, 64, 0.5, 0, 0, 1), null), new PlayerSlot(new PositionRegion(70.5, 64, 0.5, 0, 0, 1), null)),
            List.of(), GameConfigs.standard(), 1, new PositionRegion(0.5, 64, 20.5, 0, 0, 1));
        served = NavigationReadFixtures.serve(new NavigationArtifactStore(directory.resolve("navigation")), map);
    }

    @AfterEach void stop() { worker.close(); }

    private ClientNavigationDownloads downloads(Integer... preloads) {
        var manifest = new NavigationManifestPayload(UUID.randomUUID(), 1, "veiled:match", 1, PieceBytes.hash(served.table()),
            served.table().length, List.of(preloads));
        return new ClientNavigationDownloads(manifest, new ClientNavigationCache(directory.resolve("cache"), () -> 1L << 20), worker, requests::add);
    }

    private void tick(ClientNavigationDownloads downloads) throws Exception {
        downloads.tick(HERE);
        for (int read = 0; read < 2; read++) worker.submit(() -> null).workerFinished().get(5, TimeUnit.SECONDS);
        downloads.tick(HERE);
    }

    private void answer(ClientNavigationDownloads downloads, NavigationPieceAddress address, byte[] bytes) {
        int size = NavigationPieceFragmentPayload.FRAGMENT_BYTES;
        for (int index = 0; index * size < bytes.length; index++)
            downloads.fragment(new NavigationPieceFragmentPayload(address, bytes.length, index,
                Arrays.copyOfRange(bytes, index * size, Math.min(bytes.length, (index + 1) * size))));
    }

    /** Answers every request until nothing new is asked for, and returns the pieces in the order they were requested. */
    private List<Integer> serve(ClientNavigationDownloads downloads) throws Exception {
        var order = new ArrayList<Integer>();
        for (int idle = 0; idle < 5; idle++) {
            tick(downloads);
            var pending = List.copyOf(requests);
            requests.clear();
            for (var address : pending) {
                order.add(address.piece());
                answer(downloads, address, served.bytes(address.piece()));
                idle = -1;
            }
        }
        return order;
    }

    private int map(int piece) { return served.directions().pieces().get(piece).map(); }

    @Test
    void thePublishedOrderIsCoreThenMeetingThenTheOwnHouse() throws Exception {
        var order = serve(downloads(2, 0));
        assertEquals(NavigationPieceAddress.TABLE, order.removeFirst());
        var maps = order.stream().map(this::map).distinct().toList();
        assertEquals(List.of(DirectionTable.CORE, 2, 0), maps);
    }

    @Test
    void joiningTheSameMapAgainDownloadsNothing() throws Exception {
        assertFalse(serve(downloads(2, 0)).isEmpty());
        var again = downloads(2, 0);
        assertEquals(List.of(), serve(again));
        again.demand(2, HERE);
        assertEquals(List.of(), serve(again));
        assertTrue(again.complete());
    }

    @Test
    void onlyADamagedPieceIsDownloadedAgain() throws Exception {
        serve(downloads(2, 0));
        var pieces = served.directions().pieces();
        // Pieces with the same content share one cached file.
        var piece = IntStream.range(0, pieces.size()).filter(index -> map(index) == 2
            && pieces.stream().filter(other -> other.hash().equals(pieces.get(index).hash())).count() == 1).findFirst().orElseThrow();
        var hash = pieces.get(piece).hash();
        var file = directory.resolve("cache").resolve(hash.substring(0, 2)).resolve(hash + ".piece");
        Files.write(file, new byte[] {1, 2, 3});
        assertEquals(List.of(piece), serve(downloads(2, 0)));
    }

    @Test
    void guidanceOvertakesTheBackgroundAndWaitsUntilItsPiecesArrive() throws Exception {
        var downloads = downloads(0);
        downloads.demand(1, HERE);
        assertFalse(downloads.complete());
        tick(downloads);
        answer(downloads, requests.removeFirst(), served.table());
        for (int poll = 0; downloads.table() == null && poll < 5; poll++) tick(downloads);

        downloads.demand(1, HERE);
        assertFalse(downloads.complete());
        long before = downloads.revision();
        var maps = serve(downloads).stream().map(this::map).distinct().toList();
        assertTrue(maps.indexOf(1) >= 0 && (maps.indexOf(0) < 0 || maps.indexOf(1) < maps.indexOf(0)), maps.toString());
        assertTrue(downloads.complete());
        assertTrue(downloads.revision() > before);
    }

    @Test
    void aFailedPieceIsRetriedAndThenReportedAsUnavailable() throws Exception {
        var downloads = downloads();
        for (int attempt = 0; attempt < ClientNavigationDownloads.ATTEMPTS; attempt++) {
            assertFalse(downloads.failing());
            for (int wait = 0; requests.isEmpty() && wait < 100; wait++) tick(downloads);
            downloads.failed(new NavigationPieceFailurePayload(requests.removeFirst(), NavigationReadFailureKind.FAILED));
        }
        assertTrue(downloads.failing());

        for (int wait = 0; requests.isEmpty() && wait < 1000; wait++) downloads.tick(HERE);
        serve(downloads);
        assertFalse(downloads.failing());
        assertTrue(downloads.complete());
    }

    @Test
    void wrongBytesAreRejectedAndAskedForAgain() throws Exception {
        var downloads = downloads();
        tick(downloads);
        var wrong = served.table().clone();
        wrong[wrong.length / 2] ^= 1;
        var first = requests.removeFirst();
        answer(downloads, first, wrong);
        for (int wait = 0; requests.isEmpty() && wait < 100; wait++) tick(downloads);
        assertNull(downloads.table());
        assertNotEquals(first.attempt(), requests.getFirst().attempt());
    }
}
