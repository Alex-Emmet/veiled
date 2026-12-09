package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.HexFormat;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.map.model.position.PositionKind;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationReadFailurePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationRoutePayload;
import net.methanium.veiled.network.payload.spatial.VoiceMixPayload;
import net.methanium.veiled.network.view.gameplay.participant.PositionView;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.methanium.veiled.server.diagnostic.DiagnosticIssue;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.acoustic.AcousticVoiceMix;
import net.methanium.veiled.spatial.navigation.NavigationRoute;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.spatial.navigation.page.ShardedNavigationPage;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.world.phys.Vec3;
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

    private record AddressCase(NavigationTransferAddress address, String bytes) {}

    @Test
    void preservesNavigationAddressTagsAndAttempts() {
        var physical = ShardedNavigationPage.Key.nodes(new NavigationPageId(6), 7);
        var outgoing = new ShardedNavigationPage.Key(new NavigationPageId(8), 0, 2, ShardedNavigationPage.Kind.OUTGOING, 256);
        var cases = List.of(
            new AddressCase(new NavigationTransferAddress(-1), "ffffffffffffffffff0100"),
            new AddressCase(new NavigationTransferAddress(6), "0600"),
            new AddressCase(NavigationTransferAddress.authored(new PathAssetKey.ConnectionChunk(2, 3)), "8380808088808080900100"),
            new AddressCase(new NavigationTransferAddress(physical), "060107ffffffff0f0000"),
            new AddressCase(new NavigationTransferAddress(new RoadAssetKey.Point(MATCH)),
                "80808080808080808001023100" + MATCH_BYTES + "00".repeat(32)),
            new AddressCase(NavigationTransferAddress.preload(3), "ffffffffffffffffff010303"),
            new AddressCase(new NavigationTransferAddress(List.of(physical, outgoing)),
                "0604020607ffffffff0f0000080002018002"));
        for (var fixture : cases) {
            var request = new NavigationGraphRequestPayload(MATCH, 2, HASH, fixture.address().withAttempt(130));
            assertEquals(request, roundTrip(NavigationGraphRequestPayload.CODEC, request, NAV_PREFIX + fixture.bytes() + "8201"));
        }
    }

    @Test
    void keepsFailureOrdinalsAndFragmentLayout() {
        var kinds = List.of(NavigationReadFailureKind.TRANSIENT_TRANSFER, NavigationReadFailureKind.INCOMPATIBLE_ARTIFACT,
            NavigationReadFailureKind.INVALID_ARTIFACT, NavigationReadFailureKind.READ_UNAVAILABLE, NavigationReadFailureKind.BUSY);
        var address = NavigationTransferAddress.preload(3).withAttempt(130);
        String prefix = NAV_PREFIX + "ffffffffffffffffff0103038201";
        for (int ordinal = 0; ordinal < kinds.size(); ordinal++) {
            var failure = new NavigationReadFailurePayload(MATCH, 2, HASH, address, kinds.get(ordinal));
            assertEquals(failure, roundTrip(NavigationReadFailurePayload.CODEC, failure, prefix + "0" + ordinal));
        }

        var fragment = new NavigationGraphFragmentPayload(MATCH, 2, HASH, address, 2, 0, new byte[] { 1, 2 });
        var decoded = roundTrip(NavigationGraphFragmentPayload.CODEC, fragment, prefix + "0200020102");
        assertEquals(address, decoded.address());
        assertEquals(2, decoded.length());
        assertArrayEquals(fragment.bytes(), decoded.bytes());
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraphFragmentPayload(MATCH, 2, HASH,
            address, 262145, 0, new byte[16384]));
    }

    @Test
    void preservesManifestAndRouteFields() {
        var manifest = new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 16385, 2);
        assertEquals(manifest, roundTrip(NavigationManifestPayload.CODEC, manifest,
            NAV_PREFIX + "0c7665696c65643a6d6174636800000000000000038180010200"));

        var route = new NavigationRoute(List.of(new Vec3(1, 64, 3), new Vec3(2, 65, 3)), List.of(TraversalType.JUMP));
        var payload = new NavigationRoutePayload(MATCH, MatchPhase.RETURN_HOME,
            new PositionView(PositionKind.HOUSE, "veiled:match", 2, 65, 3, 1, 0, false), route);
        var encoded = MATCH_BYTES + "04010c7665696c65643a6d61746368400000000000000040504000000000004008000000000000"
            + "3ff0000000000000023ff00000000000004050000000000000400800000000000040000000000000004050400000000000"
            + "40080000000000000102";
        assertEquals(payload, roundTrip(NavigationRoutePayload.CODEC, payload, encoded));
    }

    @Test
    void validatesHistoricalAndShardedManifestRootsOnDecode() {
        var historical = ByteBuffer.allocate(132).putInt(0x564e5047).putInt(4).putLong(3)
            .putLong(132).putLong(132).position(56);
        historical.put(HexFormat.of().parseHex("b025a190ea3f94766c15e2b3792710d1422d3179a9207dd1892ffe07c4acfd8a"));
        var sharded = ByteBuffer.allocate(200).putInt(0x564e5047).putInt(8).putLong(68)
            .putLong(16, 0).putLong(68, 3).putLong(108, 200);
        var historicalHex = HexFormat.of().formatHex(historical.array());
        var shardedHex = HexFormat.of().formatHex(sharded.array());
        String identity = NAV_PREFIX + "0c7665696c65643a6d617463680000000000000003";
        String historicalBytes = identity + "8401008802";
        String shardedBytes = identity + "c801009003";
        var previous = new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 132, 0, historicalHex);
        var current = new NavigationManifestPayload(MATCH, 2, "veiled:match", 3, HASH, 200, 0, shardedHex);
        assertEquals(previous, roundTrip(NavigationManifestPayload.CODEC, previous, historicalBytes + asciiHex(historicalHex)));
        assertEquals(current, roundTrip(NavigationManifestPayload.CODEC, current, shardedBytes + asciiHex(shardedHex)));

        assertInvalidManifest(historicalBytes, historical.put(56, (byte) 0).array());
        assertInvalidManifest(shardedBytes, sharded.putLong(68, 4).array());
        assertInvalidManifest(shardedBytes, sharded.putLong(68, 3).putLong(108, 199).array());
        assertInvalidManifest(shardedBytes, sharded.putLong(108, 200).putInt(4, 14).array());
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
    void stillRejectsInvalidNavigationAddressesAndHash() {
        var key = ShardedNavigationPage.Key.nodes(new NavigationPageId(6), 7);
        assertThrows(IllegalArgumentException.class, () -> new NavigationTransferAddress(List.of(key, key)));
        assertThrows(IllegalArgumentException.class, () -> new NavigationTransferAddress(6).withAttempt(-1));
        assertThrows(IllegalArgumentException.class, () -> new NavigationGraphRequestPayload(MATCH, 2, "bad", 6));
        assertThrows(IllegalArgumentException.class,
            () -> decode(NavigationGraphRequestPayload.CODEC, NAV_PREFIX + "060409"));
    }

    private static <T> T roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T value, String expected) {
        String encoded = useBuffer(Unpooled.buffer(), output -> {
            codec.encode(output, value);
            return ByteBufUtil.hexDump(output);
        });
        assertEquals(expected, encoded);
        return decode(codec, expected);
    }

    private static void assertInvalidManifest(String prefix, byte[] root) {
        assertThrows(IllegalArgumentException.class, () -> decode(NavigationManifestPayload.CODEC,
            prefix + asciiHex(HexFormat.of().formatHex(root))));
    }

    private static String asciiHex(String ascii) {
        return HexFormat.of().formatHex(ascii.getBytes(StandardCharsets.US_ASCII));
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
