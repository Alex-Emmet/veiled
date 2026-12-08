package net.methanium.veiled.network;

import static net.methanium.veiled.network.PayloadCodecAssertions.assertRoundTrip;
import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import java.util.UUID;
import net.methanium.veiled.network.atmosphere.OpticalCaptureHintsPayload;
import net.methanium.veiled.network.atmosphere.OpticalPublicationHintsPayload;
import net.minecraft.core.BlockPos;
import net.minecraft.resources.Identifier;
import net.minecraft.world.level.ChunkPos;
import org.junit.jupiter.api.Test;

final class OpticalCaptureHintsPayloadTest {
    @Test
    void retainsTheLegacyPacketWhileAddressingTheReceiptBearingPacketSeparately() {
        var hints = new OpticalCaptureHintsPayload(Identifier.withDefaultNamespace("overworld"),
            new OpticalCaptureHintsPayload.Identity(new UUID(0, 1), "0".repeat(64), "1".repeat(64)),
            new ChunkPos(-1, 0), 5, List.of(new OpticalCaptureHintsPayload.Candidate(new BlockPos(-1, 4, 1), 26)));
        var product = new OpticalPublicationHintsPayload.Product("2".repeat(64), "3".repeat(64), 1L << 40);
        var published = new OpticalPublicationHintsPayload(hints, product);
        assertTrue(product.valid());
        assertNotEquals(hints.type(), published.type());

        assertRoundTrip(OpticalCaptureHintsPayload.CODEC, hints);
        assertRoundTrip(OpticalPublicationHintsPayload.CODEC, published);
    }

    @Test
    void requiresBothDigestsAndARevisionForAuthoredModelReuse() {
        String digest = "f".repeat(64);
        assertFalse(new OpticalPublicationHintsPayload.Product("unknown", digest, 1).valid());
        assertFalse(new OpticalPublicationHintsPayload.Product(digest, "../other", 1).valid());
        assertFalse(new OpticalPublicationHintsPayload.Product(digest, digest, 0).valid());
    }
}
