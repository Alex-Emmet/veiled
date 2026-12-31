package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFailurePayload;
import net.methanium.veiled.network.payload.spatial.VoiceMixPayload;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.methanium.veiled.server.diagnostic.DiagnosticIssue;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.acoustic.AcousticVoiceMix;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

final class SpatialWireCompatibilityTest {
    private static final UUID MATCH = new UUID(0, 1);
    private static final String MATCH_BYTES = "00000000000000000000000000000001";
    private static final String HASH = "ab".repeat(32);
    private static final String NAV_PREFIX = MATCH_BYTES + "0240" + "6162".repeat(32);
    private static final String VOICE_IDENTITIES = MATCH_BYTES + "00000000000000000000000000000003"
        + "00000000000000000000000000000007";
    private static final String VOICE_ENTRY = "00000000000000000000000000000008053ff00000000000004000000000000000"
        + "4008000000000000010a0202083fe00000000000003fe8000000000000";

    @Test
    void preservesNavigationPieceAddresses() {
        for (var fixture : Map.of(NavigationPieceAddress.TABLE, "00", 0, "01", 300, "ad02").entrySet()) {
            var address = new NavigationPieceAddress(MATCH, 2, HASH, fixture.getKey(), 130);
            var request = new NavigationPieceRequestPayload(address);
            String encoded = NAV_PREFIX + fixture.getValue() + "8201";
            assertEquals(request, roundTrip(NavigationPieceRequestPayload.CODEC, request, encoded));

            for (var kind : NavigationReadFailureKind.values()) {
                var failure = new NavigationPieceFailurePayload(address, kind);
                assertEquals(failure, roundTrip(NavigationPieceFailurePayload.CODEC, failure, encoded + "0" + kind.ordinal()));
            }
            var fragment = roundTrip(NavigationPieceFragmentPayload.CODEC,
                new NavigationPieceFragmentPayload(address, 2, 0, new byte[] { 1, 2 }), encoded + "0200020102");
            assertEquals(address, fragment.address());
            assertArrayEquals(new byte[] { 1, 2 }, fragment.bytes());
        }
    }

    @Test
    void preservesManifestFields() {
        var manifest = new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 16385, List.of(4, 1));
        assertEquals(manifest, roundTrip(NavigationManifestPayload.CODEC, manifest,
            MATCH_BYTES + "02" + "0c7665696c65643a6d61746368" + "0000000000000003" + "40" + "6162".repeat(32) + "818001" + "020401"));
    }

    @Test
    void preservesDiagnosticAndVoiceFields() {
        var detail = ActionFailureProjector.wireIssue(new DiagnosticIssue("k", List.of("x", "y"), "p", new IssueLocation(1, 2, -3)));
        var result = new ActionResultPayload("a", false, "o", List.of(), "m", List.of(), List.of(detail));
        assertEquals(result, roundTrip(ActionResultPayload.CODEC, result, "016100016f00016d0001016b02017801790170010000000100000002fffffffd"));

        var mix = new AcousticVoiceMix(1, 10, 2, 2, 8, .5, .75);
        var payload = new VoiceMixPayload(MATCH, new UUID(0, 3), new SpatialContextId(new UUID(0, 7)),
            2, 3, 4, Map.of(new UUID(0, 8), new VoiceMixPayload.Entry(5, mix, 1, 2, 3)));
        assertEquals(payload, roundTrip(VoiceMixPayload.CODEC, payload, VOICE_IDENTITIES + "02030401" + VOICE_ENTRY));
        assertThrows(IllegalArgumentException.class, () -> new VoiceMixPayload.Entry(-1, mix, 1, 2, 3));
        assertThrows(IllegalArgumentException.class,
            () -> decode(VoiceMixPayload.CODEC, VOICE_IDENTITIES + "02030402" + VOICE_ENTRY.repeat(2)));
        assertThrows(IllegalArgumentException.class,
            () -> decode(VoiceMixPayload.CODEC, VOICE_IDENTITIES + "0203048102"));
    }

    @Test
    void rejectsInvalidNavigationMessages() {
        assertThrows(IllegalArgumentException.class, () -> new NavigationPieceAddress(MATCH, 2, "bad", 6, 0));
        assertThrows(IllegalArgumentException.class, () -> new NavigationPieceAddress(MATCH, 2, HASH, 6, -1));
        assertThrows(IllegalArgumentException.class, () -> new NavigationPieceAddress(MATCH, 2, HASH, -2, 0));
        assertThrows(IllegalArgumentException.class,
            () -> new NavigationPieceFragmentPayload(new NavigationPieceAddress(MATCH, 2, HASH, 6, 0), 16385, 0, new byte[16383]));
        assertThrows(IllegalArgumentException.class, () -> new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 0, List.of()));
        assertThrows(IllegalArgumentException.class, () -> new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 9, List.of(-1)));
    }

    private static <T> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value, String expected) {
        String encoded = useBuffer(Unpooled.buffer(), output -> {
            codec.encode(output, value);
            return ByteBufUtil.hexDump(output);
        });
        assertEquals(expected, encoded);
        return decode(codec, expected);
    }

    private static <T> T decode(StreamCodec<RegistryFriendlyByteBuf, T> codec, String text) {
        return useBuffer(Unpooled.wrappedBuffer(HexFormat.of().parseHex(text)), input -> {
            T decoded = codec.decode(input);
            assertEquals(0, input.readableBytes());
            return decoded;
        });
    }

    private static <T> T useBuffer(ByteBuf bytes, Function<RegistryFriendlyByteBuf, T> operation) {
        try {
            return operation.apply(new RegistryFriendlyByteBuf(bytes, RegistryAccess.EMPTY));
        } finally {
            bytes.release();
        }
    }
}
