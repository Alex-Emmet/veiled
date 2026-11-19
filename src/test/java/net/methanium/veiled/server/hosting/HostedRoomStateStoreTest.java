package net.methanium.veiled.server.hosting;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;

import java.nio.file.*;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class HostedRoomStateStoreTest {
    @TempDir Path temporary;

    @Test void settingsAndExactReleaseCommitTogetherAndPreviousSnapshotIsRetained() throws Exception {
        var path = temporary.resolve("room.json"); var store = new HostedRoomStateStore(path);
        var old = snapshot("a", 1); var next = snapshot("b", 2);
        assertInstanceOf(HostedRoomStateStore.WriteResult.Committed.class, store.write(old));
        assertInstanceOf(HostedRoomStateStore.WriteResult.Committed.class, store.write(next));
        assertEquals(next, store.load());
        assertEquals(old, new HostedRoomStateStore(path.resolveSibling("room.json.previous")).load());
        assertInstanceOf(HostedRoomStateStore.WriteResult.Committed.class, store.reconcile(next));
        assertInstanceOf(HostedRoomStateStore.WriteResult.Uncertain.class, store.reconcile(old));
        assertEquals(next, store.load());
    }

    @Test void unreadableSnapshotIsNotOverwrittenAndInconsistentMapIdsAreRejected() throws Exception {
        Path path = temporary.resolve("room.json"); Files.writeString(path, "{broken");
        var store = new HostedRoomStateStore(path);
        assertInstanceOf(HostedRoomStateStore.WriteResult.NotCommitted.class, store.write(snapshot("a", 1)));
        assertEquals("{broken", Files.readString(path));
        var identity = new InstalledMapSelection("a".repeat(64), "map", 1, "map", 1);
        assertThrows(IllegalArgumentException.class, () -> new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), "release", identity,
            new WaitingConfig("other", WaitingRosterConfig.empty(), GameConfigOverrides.none()), 0, 0, null, null));
    }

    private HostedRoomStateStore.Snapshot snapshot(String digest, long revision) {
        var identity = new InstalledMapSelection(digest.repeat(64), "map", revision, "map", revision);
        return new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), "release_" + revision, identity,
            new WaitingConfig("map", WaitingRosterConfig.empty(), GameConfigOverrides.none()), revision, revision, UUID.randomUUID(), digest.repeat(64));
    }
}
