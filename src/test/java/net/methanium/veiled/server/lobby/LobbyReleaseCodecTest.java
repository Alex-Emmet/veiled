package net.methanium.veiled.server.lobby;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.Consumer;

import static org.junit.jupiter.api.Assertions.*;

final class LobbyReleaseCodecTest {
    @Test void historicalPricesKeepOriginalManifestBytesAndSemanticIdentity() throws IOException {
        for (int format : List.of(1, 2)) {
            var taggedBytes = fixture("format" + format + "-map9-tagged-prices.json");
            var untaggedBytes = fixture("format" + format + "-map9-untagged-prices.json");
            var tagged = LobbyReleaseCodec.decode("legacy-prices", taggedBytes);
            var untagged = LobbyReleaseCodec.decode("legacy-prices", untaggedBytes);
            assertEquals(format, untagged.release().format());
            assertArrayEquals(untaggedBytes, untagged.bytes());
            assertEquals(PackageHashes.sha256(untaggedBytes), untagged.identity().releaseManifestSha256());
            assertNotEquals(tagged.identity(), untagged.identity());
            assertTrue(LobbyReleaseCodec.sameSealedContent(tagged, untagged));
        }
    }

    @Test void decodingHistoricalLobbyGeometryNeedsNoCurrentMatchItemDefinitions() throws IOException {
        var source = StrictJson.parse(fixture("format2-map9-untagged-prices.json"));
        products(source).getAsJsonObject("notebook").addProperty("definitionId", "veiled:removed_match_item");
        var bytes = source.toString().getBytes(StandardCharsets.UTF_8);
        var document = LobbyReleaseCodec.decode("legacy-prices", bytes);
        assertArrayEquals(bytes, document.bytes());
        assertEquals("lobby", document.release().definition().id());
    }

    @Test void unknownPriceFieldsAndInexactIntegersAreRejected() throws IOException {
        List<Consumer<JsonObject>> invalidPolicies = List.of(
            price -> price.addProperty("extra", true),
            price -> price.addProperty("type", "floating"),
            price -> price.addProperty("amount", 1.5),
            price -> price.addProperty("amount", 2_147_483_648L)
        );
        var original = fixture("format2-map9-untagged-prices.json");
        for (var invalid : invalidPolicies) {
            var source = StrictJson.parse(original);
            invalid.accept(products(source).getAsJsonObject("notebook").getAsJsonObject("pricePolicy"));
            assertRejectedUnchanged(source.toString());
        }
        var unknownNested = StrictJson.parse(original);
        unknownNested.getAsJsonObject("definition").getAsJsonObject("spatial").addProperty("unknown", true);
        assertRejectedUnchanged(unknownNested.toString());
        assertRejectedUnchanged(new String(original, StandardCharsets.UTF_8)
            .replace("\"amount\": 25", "\"amount\": 25, \"amount\": 25"));
    }

    private static JsonObject products(JsonObject source) {
        return source.getAsJsonObject("definition").getAsJsonObject("gameDefaults")
            .getAsJsonObject("economy").getAsJsonObject("products");
    }

    private static void assertRejectedUnchanged(String source) {
        var bytes = source.getBytes(StandardCharsets.UTF_8);
        var input = bytes.clone();
        assertThrows(LobbyReleaseCodec.InvalidManifest.class, () -> LobbyReleaseCodec.decode("legacy-prices", input));
        assertArrayEquals(bytes, input);
    }

    private static byte[] fixture(String name) throws IOException {
        try (var input = LobbyReleaseCodecTest.class.getResourceAsStream("/lobby/releases/" + name)) {
            if (input == null) throw new IOException("Missing fixture " + name);
            byte[] bytes = input.readNBytes(LobbyReleaseCodec.MAX_BYTES + 1);
            if (bytes.length > LobbyReleaseCodec.MAX_BYTES) throw new IOException("Oversized fixture " + name);
            return bytes;
        }
    }
}
