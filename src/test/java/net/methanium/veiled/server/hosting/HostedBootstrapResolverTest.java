package net.methanium.veiled.server.hosting;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.model.WaitingRosterConfig;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.catalogue.release.InstalledMapSelection;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class HostedBootstrapResolverTest {
    @TempDir Path directory;
    private final UUID profile = UUID.randomUUID();
    private final MapRelease release = release("a");
    private final MapRelease replacement = release("b");

    @Test void authoritativeRoomSkipsTheObsoleteLegacyReaderAndResumeRequiresExactSource() throws IOException {
        var store = new HostedRoomStateStore(directory.resolve("room.json"));
        var config = new WaitingConfig(release.selection().mapId(), WaitingRosterConfig.empty(),
            GameConfigOverrides.all(GameConfigs.standard()));
        var prior = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), release.releaseId(), release.selection(),
            config, 7, 3, null, null);
        HostedBootstrapResolver.commit(store, new HostedRoomStateStore.WriteAttempt(Optional.empty(), prior));

        HostedBootstrapResolver.LegacyWaiting corrupt = () -> { throw new AssertionError("Read obsolete waiting.json"); };
        var resume = new HostLaunchRequest(profile, HostLaunchRequest.LaunchMode.RESUME_PROFILE, null, HostLaunchRequest.OverridePolicy.PRESERVE);
        assertEquals(prior, HostedBootstrapResolver.resolve(store, prior.commitId(), resume, release, GameConfigs.standard(), corrupt));
        assertThrows(HostedBootstrapResolver.IntentMismatchException.class,
            () -> HostedBootstrapResolver.resolve(store, prior.commitId(), resume, replacement, GameConfigs.standard(), corrupt));

        var selected = new HostLaunchRequest(profile, HostLaunchRequest.LaunchMode.HOST_SELECTED, replacement,
            HostLaunchRequest.OverridePolicy.PRESERVE);
        var next = HostedBootstrapResolver.resolve(store, prior.commitId(), selected, replacement, GameConfigs.standard(), corrupt);
        assertEquals(config.gameOverrides(), next.config().gameOverrides());
        assertEquals(replacement.selection(), next.selection());
        assertEquals(8, next.configRevision());
        assertEquals(next, store.load());
    }

    @Test void firstExplicitSelectionImportsLegacySettingsOnce() throws IOException {
        var store = new HostedRoomStateStore(directory.resolve("room.json"));
        var reads = new AtomicInteger();
        var legacy = new WaitingConfig("old", new WaitingRosterConfig(WaitingRosterConfig.empty().configuration(), "preset", false), null);
        var request = new HostLaunchRequest(profile, HostLaunchRequest.LaunchMode.HOST_SELECTED, release,
            HostLaunchRequest.OverridePolicy.PRESERVE);
        var next = HostedBootstrapResolver.resolve(store, null, request, release, GameConfigs.standard(), () -> {
            reads.incrementAndGet();
            return legacy;
        });
        assertEquals(1, reads.get());
        assertEquals(legacy.roster(), next.config().roster());
        assertEquals(release.selection().mapId(), next.config().mapId());
        assertEquals(next, store.load());
    }

    private static MapRelease release(String digest) {
        return new MapRelease(digest.repeat(64), "Map", "", 4,
            new InstalledMapSelection(digest.repeat(64), "map", 1, "world", 1), 100,
            new MapCompatibility("26.3", 8, 10, 3, "player-v5", "build", "registries", List.of("minecraft:overworld")), null);
    }
}
