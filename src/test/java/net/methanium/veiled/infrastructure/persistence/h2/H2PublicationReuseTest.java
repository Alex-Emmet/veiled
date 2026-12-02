package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.H2PublicationRepositoryTest.*;
import static net.methanium.veiled.map.publication.PublicationRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Map;
import java.util.Optional;
import net.methanium.veiled.map.persistence.PathSourceRepository;
import net.methanium.veiled.map.publication.PublicationReceiptBinding;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

class H2PublicationReuseTest {
    @TempDir Path directory;

    @Test
    void bindsNewReceiptToVerifiedBytesWithoutChangingTheOldRelease() throws Exception {
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 3)) {
            var repo = db.publications();
            var source = db.repository().createMap(id(1));
            var previous = intent(10, source, null, Policy.CURRENT_DRAFT);
            prepare(repo, previous, Files.writeString(directory.resolve("artifact"), "release"));
            assertEquals(State.COMMITTED, confirmed(repo.publish(previous)).state());
            var oldManifest = repo.manifest(previous.id()).orElseThrow().manifest();
            var target = intent(11, source, previous.id(), Policy.CURRENT_DRAFT);
            repo.begin(target);
            for (var kind : target.required().keySet()) {
                var old = oldManifest.artifacts().get(kind);
                var reused = repo.reuse(target, kind, previous.id());
                assertEquals(old.blob(), reused.blob());
                assertEquals(old.validationResult(), reused.validationResult());
                assertNotEquals(old.bindingDigest(), reused.bindingDigest());
                assertFalse(repo.collect(old.blob().digest()));
                assertEquals(reused, repo.reuse(target, kind, previous.id()));
            }
            assertEquals(State.COMMITTED, confirmed(repo.publish(target)).state());
            assertEquals(oldManifest, repo.manifest(previous.id()).orElseThrow().manifest());
            assertEquals(target, repo.head(source.mapId()).orElseThrow().manifest().intent());
        }
    }

    @Test
    void preservesAvailableOptionalNavigationWhileCollectorRuns() throws Exception {
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 3);
                var collector = java.util.concurrent.Executors.newSingleThreadExecutor()) {
            var repo = db.publications();
            var source = db.repository().createMap(id(1));
            var previous = intent(10, source, null, Policy.CURRENT_DRAFT);
            prepare(repo, previous, Files.writeString(directory.resolve("artifact"), "release"));
            repo.publish(previous);
            var compatibility = previous.required().get(ArtifactKind.ACOUSTIC);
            var target = new Intent(id(11), id(2), source, previous.worldSnapshot(), Optional.of(previous.id()),
                Policy.CURRENT_DRAFT, Map.of(ArtifactKind.ACOUSTIC, compatibility), Map.of(ArtifactKind.NAVIGATION, compatibility));
            repo.begin(target);
            var digest = repo.head(source.mapId()).orElseThrow().manifest().artifacts().get(ArtifactKind.ACOUSTIC).blob().digest();
            var collection = collector.submit(() -> {
                for (int attempt = 0; attempt < 100; attempt++) assertFalse(repo.collect(digest));
                return null;
            });
            repo.reuse(target, ArtifactKind.ACOUSTIC, previous.id());
            repo.reuse(target, ArtifactKind.NAVIGATION, previous.id());
            assertEquals(State.COMMITTED, confirmed(repo.publish(target)).state());
            collection.get(10, java.util.concurrent.TimeUnit.SECONDS);
            assertTrue(repo.head(source.mapId()).orElseThrow().manifest().artifacts().containsKey(ArtifactKind.NAVIGATION));
        }
    }

    @Test
    void rejectsChangedWorldSourceCompilerAndMissingArtifacts() throws Exception {
        try (var db = H2SourceDatabase.create(Files.createDirectory(directory.resolve("db")), 3)) {
            var repo = db.publications();
            var source = db.repository().createMap(id(1));
            var previous = intent(10, source, null, Policy.CURRENT_DRAFT);
            prepare(repo, previous, Files.writeString(directory.resolve("artifact"), "release"));
            repo.publish(previous);
            var compatibility = previous.required().get(ArtifactKind.ACOUSTIC);
            var changedCompiler = new Compatibility(compatibility.formatVersion(), "changed compiler",
                compatibility.semanticDigest(), compatibility.validatorIdentity());
            var targets = java.util.List.of(
                new Intent(id(11), id(2), source, PublicationReceiptBinding.digest("changed world"), Optional.of(previous.id()),
                    Policy.CURRENT_DRAFT, previous.required()),
                new Intent(id(12), id(2), new PathSourceRepository.Revision(source.mapId(), source.ordinal() + 1),
                    previous.worldSnapshot(), Optional.of(previous.id()), Policy.HISTORICAL, previous.required()),
                new Intent(id(13), id(2), source, previous.worldSnapshot(), Optional.of(previous.id()),
                    Policy.CURRENT_DRAFT, Map.of(ArtifactKind.ACOUSTIC, changedCompiler)),
                new Intent(id(14), id(2), source, previous.worldSnapshot(), Optional.of(previous.id()),
                    Policy.CURRENT_DRAFT, Map.of(ArtifactKind.MATCH_TEMPLATE, compatibility)));
            for (var target : targets)
                assertThrows(IOException.class, () -> repo.reuse(target, target.required().keySet().iterator().next(), previous.id()));
            assertThrows(IllegalArgumentException.class, () -> repo.reuse(previous, ArtifactKind.MAP_DEFINITION, previous.id()));
            assertEquals(previous.id(), repo.headId(source.mapId()).orElseThrow());
        }
    }
}
