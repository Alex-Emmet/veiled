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
    @Test void pagedRetainedBundlesAuthenticateMetadataAndRejectExtraRoots(@TempDir Path bundle) throws IOException {
        byte[] original;
        try (var input = getClass().getResourceAsStream("/lobby/releases/format2-map9-untagged-prices.json")) {
            original = input.readAllBytes();
        }
        var historical = LobbyReleaseCodec.decode("legacy-prices", original).release();
        var cancellation = new IoCancellation();
        net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory.Paged reference;
        try (var rows = net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventoryReader.inline(historical.artifacts(), cancellation)) {
            reference = net.methanium.veiled.server.lobby.inventory.LobbyPagedInventoryWriter.stage(bundle, rows, false, null, cancellation);
        }
        var prior = historical.compatibility();
        var compatibility = new net.methanium.veiled.hosting.catalogue.release.MapCompatibility(prior.minecraftVersion(),
            11, prior.acousticFormat(), prior.navigationFormat(), prior.movementProfile(), prior.veiledBuildFingerprint(),
            prior.registryProfileFingerprint(), prior.requiredStemIds());
        var requirements = new net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements(net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements.SCHEMA,
            java.util.List.of(), java.util.List.of(), "fixture", "fixture");
        var release = new net.methanium.veiled.server.lobby.LobbyRelease(historical.releaseId(),
            net.methanium.veiled.server.lobby.LobbyRelease.PAGED_INVENTORY_FORMAT, historical.movementProfile(),
            historical.definition(), reference, compatibility, historical.primaryAdapterPolicy(), requirements, UUID.randomUUID(), null);
        var bytes = net.methanium.veiled.server.lobby.codec.LobbyReleaseContentCodec.write(release);
        var document = LobbyReleaseCodec.decode(release.releaseId(), bytes);
        Files.write(bundle.resolve(VerifiedLobbyBundle.MANIFEST), bytes);
        writeTerrain(bundle, historical.artifacts());
        var owner = UUID.randomUUID();
        var pins = new SpatialArtifactPins();
        VerifiedLobbyBundle.open(bundle, owner, document.identity(), pins, cancellation);
        Files.createDirectory(bundle.resolve("inventory").resolve("unexpected"));
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
            () -> VerifiedLobbyBundle.open(bundle, owner, document.identity(), pins, cancellation));
        Files.delete(bundle.resolve("inventory").resolve("unexpected"));
        Files.delete(bundle.resolve(reference.locator()));
        org.junit.jupiter.api.Assertions.assertThrows(IOException.class,
            () -> VerifiedLobbyBundle.open(bundle, owner, document.identity(), pins, cancellation));
    }

    @Test void aRetainedHistoricalManifestKeepsItsByteIdentity(@TempDir Path bundle) throws IOException {
        byte[] bytes;
        try (var input = getClass().getResourceAsStream("/lobby/releases/format2-map9-untagged-prices.json")) {
            if (input == null) throw new IOException("Missing historical lobby release fixture");
            bytes = input.readNBytes(LobbyReleaseCodec.MAX_BYTES + 1);
        }
        var document = LobbyReleaseCodec.decode("legacy-prices", bytes);
        Files.write(bundle.resolve(VerifiedLobbyBundle.MANIFEST), bytes);
        writeTerrain(bundle, document.release().artifacts());
        var reopened = VerifiedLobbyBundle.open(bundle, UUID.randomUUID(), document.identity(),
            new SpatialArtifactPins(), new IoCancellation());
        assertArrayEquals(bytes, reopened.document().bytes());
    }

    private static void writeTerrain(Path bundle, java.util.List<net.methanium.veiled.server.lobby.LobbyRelease.Artifact> artifacts)
            throws IOException {
        for (var artifact : artifacts) {
            var path = bundle.resolve("worlds").resolve(artifact.path());
            Files.createDirectories(path.getParent());
            Files.writeString(path, artifact.path());
        }
    }
}
