package net.methanium.veiled.map.persistence;

import static net.methanium.veiled.map.fixtures.MapFixtures.map;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.persistence.h2.PathSourceStorage;
import net.methanium.veiled.infrastructure.world.PublishedMatchSource;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import net.methanium.veiled.map.publication.PublicationRepository.*;
import net.methanium.veiled.map.runtime.RuntimeMap;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class CanonicalMapForkReservationTest {
    @TempDir Path root;

    @Test
    void canonicalForkTakesTheVerifiedTargetWithoutReacquiringIt() throws Exception {
        try (var storage = new MapStorageCoordinator()) {
            var check = new MapCreationAdmission(storage, id -> {}).begin("target");
            try (var verified = check.reservation()) {
                check.verified().get(2, TimeUnit.SECONDS);
                try (var fork = new CanonicalMapFork(storage, null, Runnable::run, null, null,
                        "target", UUID.randomUUID(), UUID.randomUUID(), verified)) {
                    assertTrue(storage.conflicts("target", "target"));
                }
                assertFalse(storage.conflicts("target", "target"));
            }
        }
    }

    @Test
    void canonicalForkReleasesTheSourceAndPublicationWhenTheStorageQueueIsFull() throws Exception {
        var source = PathSourceStorage.open(root.resolve("source"), 2, 4);
        try (var storage = new MapStorageCoordinator()) {
            var definition = map("original", 1);
            var actor = UUID.randomUUID();
            var revision = source.ensureSource(definition);
            var publications = source.publications();
            var digest = PublicationReceiptBinding.digest("payload");
            var compatibility = new Compatibility(1, "test-compiler", digest, "test-validator");
            var intent = new Intent(UUID.randomUUID(), actor, revision, digest, Optional.empty(), Policy.CURRENT_DRAFT,
                Map.of(ArtifactKind.ACOUSTIC, compatibility));
            publications.begin(intent);
            publications.install(intent, ArtifactKind.ACOUSTIC, path -> Files.writeString(path, "payload"),
                path -> new ValidatedArtifact(new Blob(new Digest(PackageHashes.sha256(path)), Files.size(path),
                    "application/octet-stream"), compatibility, digest));
            assertEquals(State.COMMITTED, assertInstanceOf(Confirmed.class, publications.publish(intent)).outcome().state());

            var selected = new PublishedMatchSource(definition, revision.mapId(), intent.id(), publications);
            var repository = new MapRepository(new MapStore(root.resolve("maps")), new MapValidationService(), source);
            var materializing = new CountDownLatch(1);
            var materialized = new CompletableFuture<RuntimeMap>();
            try (var fork = new CanonicalMapFork(storage, null, Runnable::run, repository, selected,
                    "target", UUID.randomUUID(), actor); var queued = storage.reserve("other", "other")) {
                var result = fork.create(() -> {
                    materializing.countDown();
                    return materialized;
                });
                assertTrue(materializing.await(10, TimeUnit.SECONDS));

                var working = new CountDownLatch(1);
                var release = new CountDownLatch(1);
                var blocking = storage.submit(queued, () -> {
                    working.countDown();
                    return release.await(10, TimeUnit.SECONDS);
                });
                var pending = new CompletableFuture<?>[32];
                try {
                    assertTrue(working.await(10, TimeUnit.SECONDS));
                    for (int i = 0; i < pending.length; i++) pending[i] = storage.submit(queued, () -> null);
                    var shutdown = source.close();
                    fork.close();
                    assertTrue(result.cancel(false));
                    assertTrue(storage.conflicts("target", "target"));
                    assertFalse(shutdown.isDone());

                    materialized.completeExceptionally(new IllegalStateException("Fixture stops before publishing terrain"));
                    assertFalse(storage.conflicts("target", "target"));
                    shutdown.get(10, TimeUnit.SECONDS);
                } finally {
                    materialized.completeExceptionally(new IllegalStateException("Fixture finished"));
                    release.countDown();
                    assertTrue(blocking.get(10, TimeUnit.SECONDS));
                    for (var operation : pending) {
                        if (operation != null) operation.get(10, TimeUnit.SECONDS);
                    }
                }
            }
        } finally {
            source.close().get(10, TimeUnit.SECONDS);
        }
    }
}
