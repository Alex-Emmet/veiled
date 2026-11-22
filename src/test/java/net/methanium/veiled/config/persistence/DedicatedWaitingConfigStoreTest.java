package net.methanium.veiled.config.persistence;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.config.model.GameConfigOverrides;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.infrastructure.persistence.AtomicDocumentStore;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class DedicatedWaitingConfigStoreTest {
    @TempDir Path directory;

    @Test void revisionAndOperationIdentitySurviveReopen() throws IOException {
        var path = directory.resolve("waiting.json");
        var store = new DedicatedWaitingConfigStore(path);
        assertEquals(Optional.empty(), store.open());
        assertFalse(Files.exists(path));

        var document = new WaitingConfigurationDocument(1, UUID.randomUUID(), 41,
            new WaitingConfig("next-map", null, GameConfigOverrides.all(GameConfigs.standard())),
            UUID.randomUUID(), "a".repeat(64));
        var attempt = store.prepare(Optional.empty(), document);
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(attempt));

        var reopened = new DedicatedWaitingConfigStore(path).open().orElseThrow();
        assertEquals(document, reopened.value());
        assertEquals(attempt.identity().candidateSha256(), reopened.sha256());
    }

    @Test void malformedCurrentAndFutureDocumentsArePreserved() throws IOException {
        var path = directory.resolve("waiting.json");
        var store = new DedicatedWaitingConfigStore(path);
        var encoded = WaitingConfigCodec.encode(DedicatedWaitingConfigStore.defaults());
        var invalid = StrictJson.parse(encoded);
        invalid.getAsJsonObject("config").remove("gameOverrides");
        byte[] malformed = invalid.toString().getBytes(StandardCharsets.UTF_8);
        Files.write(path, malformed);
        assertThrows(IOException.class, store::open);
        assertArrayEquals(malformed, Files.readAllBytes(path));

        String future = "{\"schema\":2,\"config\":{}}";
        Files.writeString(path, future);
        assertThrows(IOException.class, store::open);
        assertEquals(future, Files.readString(path));
        assertFalse(Files.exists(path.resolveSibling("waiting.json.previous")));
    }

    @Test void legacyMigrationPreservesExactOriginalBytesAndHistoricalFields() throws IOException {
        var path = directory.resolve("waiting.json");
        byte[] bytes = """
            {
              "mapId": "missing-map",
              "roster": {
                "configuration": {
                  "publicCounts": {"villagers": 1, "burdeners": 0, "accomplices": 0, "instigators": 1},
                  "possibleRoleIds": ["unknown-role"]
                },
                "sourcePresetId": "preset"
              },
              "gameOverrides": {"nightResolutionPromptTicks": 99, "positionGraceTicks": 12}
            }
            """.getBytes(StandardCharsets.UTF_8);
        Files.write(path, bytes);

        var legacy = LegacyWaitingConfigDecoder.read(path);
        assertArrayEquals(bytes, Files.readAllBytes(path));
        assertEquals("missing-map", legacy.mapId());
        assertEquals(java.util.Set.of("unknown-role"), legacy.roster().configuration().possibleRoleIds());
        assertEquals(true, legacy.roster().automaticallyAdapt());
        assertEquals(99L, legacy.gameOverrides().triggeredPromptTimeoutTicks());
        assertEquals(null, legacy.gameOverrides().positionCorrectionGraceTicks());

        var store = new DedicatedWaitingConfigStore(path);
        var migrated = store.open().orElseThrow();
        assertEquals(legacy, migrated.value().config());
        assertEquals(migrated.value(), store.open().orElseThrow().value());
        assertArrayEquals(bytes, Files.readAllBytes(path.resolveSibling("waiting.json.legacy-" + PackageHashes.sha256(bytes) + ".json")));
    }

    @Test void legacyFullConfigurationsReadBackWithEconomyPolicies() throws IOException {
        var path = directory.resolve("waiting.json");
        var store = new DedicatedWaitingConfigStore(path);
        var timing = WaitingConfigCodec.GSON.toJsonTree(GameConfigs.standard()).getAsJsonObject();
        timing.remove("voterTurnStepTicks");
        var timeout = timing.remove("triggeredPromptTimeoutTicks");
        timing.add("nightResolutionPromptTicks", timeout);
        timing.addProperty("positionGraceTicks", 42);
        var timingDocument = new com.google.gson.JsonObject();
        timingDocument.add("gameConfig", timing);
        Files.writeString(path, timingDocument.toString());

        var first = store.open().orElseThrow().value();
        assertEquals(timeout.getAsLong(), first.config().gameOverrides().triggeredPromptTimeoutTicks());
        assertEquals(5L, first.config().gameOverrides().voterTurnStepTicks());
        assertEquals(GameConfigs.standard().economy(), first.config().gameOverrides().economy());
        assertEquals(first, store.open().orElseThrow().value());

        var flat = WaitingConfigCodec.GSON.toJsonTree(GameConfigs.standard()).getAsJsonObject();
        flat.remove("maxNominationsByPlayer");
        var legacy = new com.google.gson.JsonObject();
        legacy.add("gameConfig", flat);
        Files.writeString(path, legacy.toString());
        var second = store.open().orElseThrow().value();
        assertEquals(GameConfigs.standard().maxNominationsByPlayer(), second.config().gameOverrides().maxNominationsByPlayer());
        assertEquals(second, store.open().orElseThrow().value());
    }

    @Test void unsupportedReplacementRetainsPriorAndForeignOrMissingMainIsNeverOverwritten() throws IOException {
        var path = directory.resolve("waiting.json");
        var store = new DedicatedWaitingConfigStore(path);
        var initial = store.prepare(Optional.empty(), DedicatedWaitingConfigStore.defaults());
        assertInstanceOf(DurableWriteResult.Committed.class, store.write(initial));
        var prior = store.open();

        var denied = new DedicatedWaitingConfigStore(path, new AtomicDocumentStore.FileOperations() {
            @Override public void atomicReplace(Path staging, Path target) throws IOException {
                if (target.equals(path)) throw new AtomicMoveNotSupportedException(staging.toString(), target.toString(), "fixture");
                AtomicDocumentStore.FileOperations.super.atomicReplace(staging, target);
            }
        });
        var candidate = new WaitingConfigurationDocument(1, UUID.randomUUID(), 1,
            new WaitingConfig("next", null, null), null, null);
        var attempt = denied.prepare(prior, candidate);
        assertInstanceOf(DurableWriteResult.NotCommitted.class, denied.write(attempt));
        assertArrayEquals(prior.orElseThrow().bytes(), Files.readAllBytes(path));

        Files.writeString(path, "foreign");
        assertInstanceOf(DurableWriteResult.Unresolved.class, denied.write(attempt));
        assertEquals("foreign", Files.readString(path));

        Files.delete(path);
        assertInstanceOf(DurableWriteResult.Unresolved.class, denied.reconcile(attempt));
        assertFalse(Files.exists(path));
        assertThrows(IOException.class, denied::open);
    }
}
