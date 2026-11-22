package net.methanium.veiled.server.lobby.bootstrap;

import net.methanium.veiled.infrastructure.world.SpatialArtifactPins;
import net.methanium.veiled.infrastructure.world.storage.IoCancellation;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;

final class VerifiedLobbyBundleCodecTest {
    @Test void aRetainedHistoricalManifestKeepsItsByteIdentity(@TempDir Path bundle) throws IOException {
        byte[] bytes;
        try (var input = getClass().getResourceAsStream("/lobby/releases/format2-map9-untagged-prices.json")) {
            if (input == null) throw new IOException("Missing historical lobby release fixture");
            bytes = input.readNBytes(LobbyReleaseCodec.MAX_BYTES + 1);
        }
        var document = LobbyReleaseCodec.decode("legacy-prices", bytes);
        Files.write(bundle.resolve(VerifiedLobbyBundle.MANIFEST), bytes);
        for (var artifact : document.release().artifacts()) {
            var path = bundle.resolve("worlds").resolve(artifact.path());
            Files.createDirectories(path.getParent());
            Files.writeString(path, artifact.path());
        }
        var reopened = VerifiedLobbyBundle.open(bundle, UUID.randomUUID(), document.identity(),
            new SpatialArtifactPins(), new IoCancellation());
        assertArrayEquals(bytes, reopened.document().bytes());
    }
}
