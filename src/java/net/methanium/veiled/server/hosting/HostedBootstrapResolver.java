package net.methanium.veiled.server.hosting;

import net.methanium.veiled.config.model.GameConfig;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigResolver;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.config.validation.ConfigValidator;
import net.methanium.veiled.config.validation.GameConfigValidator;

import java.io.IOException;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.hosting.HostLaunchRequest;
import net.methanium.veiled.hosting.catalogue.release.MapRelease;

/** Runs on the storage worker. Never restores a different source after world construction. */
public final class HostedBootstrapResolver {
    private HostedBootstrapResolver() {}
    public static final class IntentMismatchException extends IOException {
        public IntentMismatchException(){super("Resolved launch source differs from adopted room selection");}
    }
    @FunctionalInterface
    public interface LegacyWaiting {
        WaitingConfig load() throws IOException;
    }

    public static HostedRoomStateStore.Snapshot resolve(HostedServerContext context, LegacyWaiting legacy) throws IOException {
        var store = new HostedRoomStateStore(context.storage().profileRoot().resolve("room.json"));
        var source = context.source();
        return resolve(store, context.expectedCommit(), context.launch(), source.release(), source.definition().gameDefaults(), legacy);
    }

    static HostedRoomStateStore.Snapshot resolve(HostedRoomStateStore store, UUID expectedCommit, HostLaunchRequest launch,
            MapRelease requested, GameConfig mapDefaults, LegacyWaiting legacy) throws IOException {
        var prior = store.loadIfPresent();
        var previous = prior.orElse(null);
        if (!Objects.equals(expectedCommit, previous == null ? null : previous.commitId()))
            throw new IOException("Room changed during bootstrap");
        if (launch.mode() == HostLaunchRequest.LaunchMode.RESUME_PROFILE) {
            if (previous == null || !requested.selection().equals(previous.selection())
                    || !requested.releaseId().equals(previous.releaseId()))
                throw new IntentMismatchException();
            return previous;
        }
        var retained = previous == null ? legacy.load() : previous.config();
        var overrides = launch.overrides() == HostLaunchRequest.OverridePolicy.CLEAR
            ? GameConfigOverrides.none() : retained.gameOverrides();
        var config = new WaitingConfig(requested.selection().mapId(), retained.roster(), overrides);
        ConfigValidator.validate(config);
        GameConfigValidator.validate(GameConfigResolver.resolve(mapDefaults, config.gameOverrides()));
        var next = new HostedRoomStateStore.Snapshot(1, UUID.randomUUID(), requested.releaseId(), requested.selection(), config,
            previous == null ? 0 : Math.incrementExact(previous.configRevision()),
            previous == null ? 1 : requested.selection().equals(previous.selection()) ? previous.selectionRevision()
                : Math.incrementExact(previous.selectionRevision()), null, null);
        return commit(store, new HostedRoomStateStore.WriteAttempt(prior, next));
    }

    static HostedRoomStateStore.Snapshot commit(HostedRoomStateStore store, HostedRoomStateStore.WriteAttempt attempt)
            throws IOException {
        var result = store.write(attempt);
        Throwable cause = null;
        if (result instanceof HostedRoomStateStore.WriteResult.Unresolved uncertain) {
            cause = uncertain.cause();
            result = store.reconcile(attempt);
        }

        return switch (result) {
            case HostedRoomStateStore.WriteResult.CandidateCommitted committed -> attempt.candidate();
            case HostedRoomStateStore.WriteResult.PriorRetained retained ->
                throw new IOException("Requested bootstrap snapshot was not applied", cause);
            case HostedRoomStateStore.WriteResult.NotCommitted rejected ->
                throw new IOException("Cannot commit bootstrap snapshot", rejected.cause());
            case HostedRoomStateStore.WriteResult.Unresolved unresolved ->
                throw new IOException("Cannot establish the durable bootstrap snapshot", unresolved.cause());
        };
    }
}
