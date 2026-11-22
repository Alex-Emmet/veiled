package net.methanium.veiled.server.setup;

import com.google.gson.Gson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.VersionedJsonEnvelope;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

import java.io.IOException;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;

public final class KnownPlayerDirectory {
    public record Identity(UUID playerId, String name, long lastSeenMillis) {
        public Identity {
            WaitingRoster.validateIdentity(playerId, name);
            if (lastSeenMillis < 0) throw new IllegalArgumentException("Negative last-seen time");
        }
    }

    public static final class Store {
        private static final Gson JSON = new Gson();
        private static final String TYPE = "veiled-known-player-directory";
        private final Path path;

        Store(Path path) {
            this.path = path;
        }

        public List<Identity> load() throws IOException {
            if (!LobbyRosterDocumentStore.exists(path)) return List.of();
            try {
                var payload = VersionedJsonEnvelope.unwrapOrLegacy(StrictJson.read(path, 16 * 1024 * 1024),
                    TYPE, java.util.Set.of("identities"));
                var document = StrictJson.decode(payload, Document.class);
                if (document.identities().stream().map(Identity::playerId).distinct().count() != document.identities().size()) {
                    throw new IOException("Duplicate known-player identities");
                }
                return document.identities();
            } catch (RuntimeException failure) {
                throw new IOException("Invalid known player directory", failure);
            }
        }

        public void write(List<Identity> identities) throws IOException {
            var merged = new LinkedHashMap<UUID, Identity>();
            for (var identity : load()) merged.put(identity.playerId(), identity);
            for (var identity : identities) merged.merge(identity.playerId(), identity,
                (earlier, latest) -> latest.lastSeenMillis() >= earlier.lastSeenMillis() ? latest : earlier);
            var payload = JSON.toJsonTree(new Document(List.copyOf(merged.values()))).getAsJsonObject();
            LobbyRosterDocumentStore.replace(path, VersionedJsonEnvelope.wrap(TYPE, payload).toString());
        }

        private record Document(List<Identity> identities) {
            private Document {
                identities = List.copyOf(identities);
            }
        }
    }

    private static final int RETRY_TICKS = 100;
    private final LinkedHashMap<UUID, Identity> identities = new LinkedHashMap<>();
    private final Store store;
    private final WorldIoExecutor worker = new WorldIoExecutor("Veiled-Known-Players", 1);
    private CompletableFuture<Void> writing;
    private long changed, saved, submitted, retryAt;

    public KnownPlayerDirectory(Store store, List<Identity> restored) {
        this.store = store;
        restored.forEach(identity -> identities.put(identity.playerId(), identity));
    }

    public void remember(UUID player, String name) {
        identities.put(player, new Identity(player, name, System.currentTimeMillis()));
        changed++;
    }

    public Optional<String> name(UUID player) {
        return Optional.ofNullable(identities.get(player)).map(Identity::name);
    }

    public Optional<UUID> find(String name) {
        return identities.values().stream().filter(identity -> identity.name().equalsIgnoreCase(name))
            .max(java.util.Comparator.comparingLong(Identity::lastSeenMillis)).map(Identity::playerId);
    }

    public List<Identity> entries() {
        return List.copyOf(identities.values());
    }

    public void tick(long tick) {
        if (writing != null && writing.isDone()) {
            try {
                writing.join();
                saved = submitted;
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Known player directory write failed; retry scheduled", failure);
                retryAt = tick + RETRY_TICKS;
            } finally {
                writing = null;
            }
        }
        if (writing == null && changed != saved && tick >= retryAt) submit();
    }

    private void submit() {
        var snapshot = entries();
        submitted = changed;
        var submittedWrite = worker.<Void>submit(() -> {
            store.write(snapshot);
            return null;
        });
        writing = submittedWrite.workerFinished().thenCompose(ignored -> submittedWrite.completion());
    }

    private java.util.concurrent.CompletableFuture<Void> drained;

    public java.util.concurrent.CompletableFuture<Void> beginClose() {
        if (drained == null) {
            if (changed != submitted) submit();
            drained = worker.drain();
        }
        return drained;
    }

    public void finishClose() {
        if (writing != null) {
            try {
                writing.join();
            } catch (RuntimeException failure) {
                net.methanium.veiled.Veiled.LOGGER.warn("Could not save advisory known-player names before shutdown", failure);
            }
        }
    }
}
