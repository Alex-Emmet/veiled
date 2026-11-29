package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.H2PublicationRepositoryTest.*;
import static net.methanium.veiled.map.publication.PublicationRepository.*;
import static org.junit.jupiter.api.Assertions.*;

import java.nio.file.Files;
import java.nio.file.Path;
import net.methanium.veiled.map.persistence.PathSourceRepository.Revision;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

@Tag("recovery-process")
final class H2PublicationCrashTest {
    private static final Revision SOURCE = new Revision(id(1), 0);
    private static final Intent OLD = intent(10, SOURCE, null, Policy.CURRENT_DRAFT);
    private static final Intent NEW = intent(11, SOURCE, OLD.id(), Policy.CURRENT_DRAFT);
    private static final Blob NEXT = blob("next release");

    @TempDir Path directory;

    @Test
    void recoversFromForcedStagingThroughRepeatedUncleanReopen() throws Exception {
        Path path = Files.createDirectory(directory.resolve("db"));
        try (var db = H2SourceDatabase.create(path, 2)) {
            db.repository().createMap(SOURCE.mapId());
            var original = Files.writeString(directory.resolve("old.bin"), "old release");
            prepare(db.publications(), OLD, original);
            assertEquals(State.COMMITTED, confirmed(db.publications().publish(OLD)).state());
        }
        Files.writeString(directory.resolve("next.bin"), "next release");

        for (var step : new String[]{"staging", "registered", "linked", "committed", "reopen"}) {
            crash(step);
            try (var db = H2SourceDatabase.open(path, 2)) {
                var repo = db.publications();
                var head = repo.head(SOURCE.mapId()).orElseThrow();
                boolean committed = step.equals("committed") || step.equals("reopen");
                assertEquals(committed ? NEW : OLD, head.manifest().intent());
                assertTrue(head.unavailableReason().isEmpty());
                assertEquals(committed ? State.COMMITTED : State.PENDING, repo.outcome(NEW).orElseThrow().state());
                var pending = repo.pending(SOURCE.mapId(), java.util.Optional.empty(), 2);
                assertEquals(committed ? java.util.List.of() : java.util.List.of(NEW), pending.intents());
                assertFalse(repo.collect(NEXT.digest()));
            }
        }
    }

    @Test
    void reconcilesClaimAndQuarantineAcrossProcessExit() throws Exception {
        Path path = Files.createDirectory(directory.resolve("db"));
        try (var db = H2SourceDatabase.create(path, 2)) {
            var encoded = Files.writeString(directory.resolve("next.bin"), "next release");
            db.publications().storeRetained(H2PublicationRepository.RootKind.SOURCE, id(20), NEXT, encoded);
            db.publications().release(H2PublicationRepository.RootKind.SOURCE, id(20), NEXT.digest());
        }
        crash("claimed");
        try (var db = H2SourceDatabase.open(path, 2)) {
            assertThrows(java.io.IOException.class, () -> db.publications().open(NEXT));
        }
        crash("quarantined");
        try (var db = H2SourceDatabase.open(path, 2)) {
            assertTrue(db.publications().collect(NEXT.digest()));
            assertFalse(db.publications().collect(NEXT.digest()));
        }
    }

    private void crash(String step) throws Exception {
        var java = Path.of(System.getProperty("java.home"), "bin", "java");
        var log = directory.resolve(step + ".log");
        var process = new ProcessBuilder(java.toString(), "-cp", System.getProperty("veiled.test.runtimeClasspath"),
            CrashWorker.class.getName(), directory.toString(), step)
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        H2PathSourceRepositoryTest.waitForCrash(process, log);
    }

    public static final class CrashWorker {
        public static void main(String[] args) throws Exception {
            var testRoot = Path.of(args[0]);
            var database = testRoot.resolve("db");
            var db = H2SourceDatabase.open(database, 2);
            var repo = db.publications();
            var files = new PublicationFiles(database.resolve("publication-blobs"));
            switch (args[1]) {
                case "staging" -> {
                    repo.begin(NEW);
                    var staged = files.stage(testRoot.resolve("next.bin"));
                    PublicationFiles.verify(staged, NEXT);
                }
                case "registered" -> db.read(connection -> {
                    PublicationBlobReferences.register(connection, NEW, ArtifactKind.ACOUSTIC,
                        receipt("next release", NEW, ArtifactKind.ACOUSTIC));
                    PublicationBlobReferences.register(connection, NEW, ArtifactKind.NAVIGATION,
                        receipt("next release", NEW, ArtifactKind.NAVIGATION));
                    return null;
                });
                case "linked" -> {
                    var staged = files.stage(testRoot.resolve("next.bin"));
                    Files.createLink(files.path(NEXT.digest()), staged);
                }
                case "committed" -> assertEquals(State.COMMITTED, confirmed(repo.publish(NEW)).state());
                case "reopen" -> assertEquals(State.COMMITTED, repo.outcome(NEW).orElseThrow().state());
                case "claimed" -> db.read(connection -> Jdbc.update(connection,
                    "UPDATE publication_blob SET collection_state = 'CLAIMED' WHERE digest = ?", PublicationRows.bytes(NEXT.digest())));
                case "quarantined" -> files.quarantine(NEXT.digest());
                default -> throw new IllegalArgumentException(args[1]);
            }
            Runtime.getRuntime().halt(17);
        }
    }
}
