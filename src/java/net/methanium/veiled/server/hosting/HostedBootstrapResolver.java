package net.methanium.veiled.server.hosting;

import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.validation.GameConfigValidator;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.HostLaunchRequest;

/** Runs on the storage worker. Never restores a different source after world construction. */
public final class HostedBootstrapResolver {
    private HostedBootstrapResolver() {}
    public static final class IntentMismatchException extends IOException {
        public IntentMismatchException(){super("Resolved launch source differs from adopted room selection");}
    }
    public static HostedRoomStateStore.Snapshot resolve(HostedServerContext context, WaitingConfig legacy) throws IOException {
        var store = new HostedRoomStateStore(context.storage().profileRoot().resolve("room.json"));
        var previous = store.exists() ? store.load() : null;
        if (!Objects.equals(context.expectedCommit(), previous == null ? null : previous.commitId()))
            throw new IOException("Room changed during bootstrap");
        var requested = context.source();
        if (context.launch().mode() == HostLaunchRequest.LaunchMode.RESUME_PROFILE) {
            if (previous == null || !requested.selection().equals(previous.selection())
                    || !requested.release().releaseId().equals(previous.releaseId()))
                throw new IntentMismatchException();
            return previous;
        }
        var retained = previous == null ? legacy : previous.config();
        var overrides = context.launch().overrides() == HostLaunchRequest.OverridePolicy.CLEAR
            ? GameConfigOverrides.none() : retained.gameOverrides();
        var config = new WaitingConfig(requested.selection().mapId(), retained.roster(), overrides);
        ConfigValidator.validate(config);
        GameConfigValidator.validate(GameConfigResolver.resolve(requested.definition().gameDefaults(), config.gameOverrides()));
        var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), requested.release().releaseId(), requested.selection(), config,
            previous == null ? 0 : Math.incrementExact(previous.configRevision()),
            previous == null ? 1 : requested.selection().equals(previous.selection()) ? previous.selectionRevision()
                : Math.incrementExact(previous.selectionRevision()), null, null);
        var result = store.write(next);
        if (result instanceof HostedRoomStateStore.WriteResult.Uncertain) result = store.reconcile(next);
        if (!(result instanceof HostedRoomStateStore.WriteResult.Committed)) throw new IOException("Cannot commit bootstrap snapshot");
        return next;
    }
}
