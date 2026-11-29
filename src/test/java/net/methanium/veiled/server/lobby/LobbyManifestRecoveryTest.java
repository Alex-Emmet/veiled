package net.methanium.veiled.server.lobby;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import net.methanium.veiled.infrastructure.persistence.DurableWriteResult;
import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import static org.junit.jupiter.api.Assertions.*;

class LobbyManifestRecoveryTest {
    @TempDir Path temporary;
    private static final String BASENAME = "legacy unexpected.json";
    private static final UUID OPERATION = UUID.fromString("ffb8cdf1-54d1-48a7-b190-884d5d51b4e7");

    @Test
    void inspectionReportsMalformedOversizedAndFutureManifestEvidence() throws IOException {
        Files.writeString(temporary.resolve("malformed.json"), "{broken");
        Files.writeString(temporary.resolve("future.json"), "{\"format\":900}");
        Files.write(temporary.resolve("oversized.json"), new byte[LobbyReleaseCodec.MAX_BYTES + 1]);

        var inventory = inventory(temporary, new SpatialArtifactPins());
        var snapshot = inventory.snapshot();
        assertFalse(snapshot.complete());
        var cancellation = new IoCancellation();

        for (String code : List.of("malformed", "unsupported-format", "oversized")) {
            Path file = temporary.resolve((code.equals("unsupported-format") ? "future" : code) + ".json");
            var row = snapshot.entries().stream().filter(entry -> entry.path().equals(file)).findFirst().orElseThrow();
            var evidence = inventory.manifestRecovery().inspect(snapshot, row.incidentId(), cancellation);
            assertEquals(code, evidence.diagnosticCode());
            assertEquals(file.getFileName().toString(), evidence.basename());
            assertEquals(Files.size(file), evidence.byteLength());
        }
    }

    @Tag("recovery-process")
    @Test
    void reopenReconcilesRawBytesAfterQuarantineRename() throws Exception {
        byte[] original = "not json".getBytes(java.nio.charset.StandardCharsets.UTF_8);
        Files.write(temporary.resolve(BASENAME), original);
        var classpath = System.getProperty("veiled.test.runtimeClasspath");
        assertNotNull(classpath);
        String launcher = System.getProperty("os.name").startsWith("Windows") ? "java.exe" : "java";
        var java = Path.of(System.getProperty("java.home"), "bin", launcher);
        var log = temporary.resolve("process.log");
        var child = new ProcessBuilder(java.toString(), "-cp", classpath, CrashProcess.class.getName(), temporary.toString())
            .redirectErrorStream(true).redirectOutput(log.toFile()).start();
        try {
            assertTrue(child.waitFor(30, TimeUnit.SECONDS));
            assertEquals(71, child.exitValue(), Files.readString(log));
        } finally {
            if (child.isAlive()) child.destroyForcibly().waitFor(30, TimeUnit.SECONDS);
        }

        var pins = new SpatialArtifactPins();
        var inventory = inventory(temporary, pins);
        assertFalse(inventory.snapshot().complete());
        assertFalse(pins.retentionComplete());
        var cancellation = new IoCancellation();
        var result = inventory.manifestRecovery().reconcile(OPERATION, null, cancellation);
        assertInstanceOf(DurableWriteResult.Committed.class, result);
        var archive = ((DurableWriteResult.Committed<LobbyManifestRecovery.Quarantined>) result).value().archive();
        assertArrayEquals(original, Files.readAllBytes(archive));
        assertFalse(Files.exists(temporary.resolve(BASENAME)));
        assertTrue(inventory.rebuild(cancellation).complete());
        assertTrue(pins.retentionComplete());
    }

    public static final class CrashProcess {
        public static void main(String[] args) throws IOException {
            Path directory = Path.of(args[0]);
            var pins = new SpatialArtifactPins();
            var snapshot = inventory(directory, pins).snapshot();
            var recovery = new LobbyManifestRecovery(directory, pins, step -> {
                if (step.equals("after-manifest-quarantine")) Runtime.getRuntime().halt(71);
            });
            var cancellation = new IoCancellation();
            var evidence = recovery.inspect(snapshot, snapshot.entries().getFirst().incidentId(), cancellation);
            recovery.quarantine(new LobbyManifestRecovery.QuarantineRequest(OPERATION, evidence), cancellation);
        }
    }

    private static LobbyReleaseInventory inventory(Path directory, SpatialArtifactPins pins) {
        return new LobbyReleaseStore(directory, directory, null, null, pins).inventory();
    }
}
