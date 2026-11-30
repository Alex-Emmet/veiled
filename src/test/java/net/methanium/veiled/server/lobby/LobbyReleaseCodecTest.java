package net.methanium.veiled.server.lobby;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationArtifactCodec;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationMetadata;
import net.methanium.veiled.map.authoring.MapDraft;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.UUID;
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

        products(source).getAsJsonObject("notebook").addProperty("kind", "INSTANT_DEVELOPER");
        assertRejectedUnchanged(source.toString());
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

    @Test void boundPathReleaseSealsBindingsAndHistoricalFormatsKeepTheirBytes() throws IOException {
        String id = "legacy-prices";
        var legacy = LobbyReleaseCodec.decode(id, fixture("format2-map9-tagged-prices.json")).release();
        var draft = MapDraft.from(legacy.definition());
        var spawn = draft.daySpawn();
        var marker = new PathPoint(new UUID(0, 1), spawn.x(), spawn.y(), spawn.z());
        var unbound = new PathNetworkDefinition(List.of(marker), List.of());
        var paths = unbound.setBinding(DestinationKey.of(spawn), List.of(marker.id()));
        draft.setPaths(paths);
        var prior = legacy.compatibility();
        var compatibility = new MapCompatibility(prior.minecraftVersion(), MapDefinition.CURRENT_SCHEMA, prior.acousticFormat(), 7,
            prior.movementProfile(), prior.veiledBuildFingerprint(), prior.registryProfileFingerprint(), prior.requiredStemIds());
        var requirements = new LobbyContentRequirements(LobbyContentRequirements.SCHEMA, List.of(), List.of(),
            "fixture-acoustics", NavigationMetadata.AUTHORED_PATH_SEMANTICS);
        var release = new LobbyRelease(id, LobbyRelease.BOUND_PATH_SOURCE_FORMAT, legacy.movementProfile(), draft.build(legacy.definition().revision()),
            legacy.artifacts(), compatibility, legacy.primaryAdapterPolicy(), requirements);
        var current = LobbyReleaseCodec.encode(release);
        assertEquals(paths, LobbyReleaseCodec.decode(id, current).release().definition().paths());
        assertCartographyFormats(release);

        var historical = StrictJson.parse(current);
        historical.getAsJsonObject("definition").getAsJsonObject("paths").remove("destinationBindings");
        assertRejectedUnchanged(historical.toString());

        historical.addProperty("format", 4);
        historical.getAsJsonObject("definition").addProperty("schema", 2);
        historical.getAsJsonObject("compatibility").addProperty("mapSchema", 10);
        historical.getAsJsonObject("compatibility").addProperty("navigationFormat", 5);
        var historicalV4 = historical.toString().getBytes(StandardCharsets.UTF_8);
        var decodedV4 = LobbyReleaseCodec.decode(id, historicalV4);
        assertArrayEquals(historicalV4, decodedV4.bytes());
        assertEquals(unbound, decodedV4.release().definition().paths());

        historical.addProperty("format", 3);
        historical.add("definition", historical.getAsJsonObject("definition").getAsJsonObject("geometry"));
        var contract = historical.getAsJsonObject("compatibility");
        contract.addProperty("mapSchema", 9);
        contract.addProperty("navigationFormat", 4);
        historical.getAsJsonObject("contentRequirements").addProperty("navigationSemantics", NavigationArtifactCodec.SEMANTICS);
        var bytes = historical.toString().getBytes(StandardCharsets.UTF_8);
        var decoded = LobbyReleaseCodec.decode(id, bytes);
        assertArrayEquals(bytes, decoded.bytes());
        assertEquals(PathNetworkDefinition.EMPTY, decoded.release().definition().paths());
        historical.remove("contentRequirements");
        assertRejectedUnchanged(historical.toString());
    }

    private static void assertCartographyFormats(LobbyRelease release) throws IOException {
        var page = new MapPage("base", "Test page", 32, 32, new MapProjection(0, 0, 0, 0, 1, 1),
            MapDrawing.empty(), List.of(), List.of());
        var book = new CartographyDefinition("base", false, CartographyDefinition.PageFallback.BASE_PAGE, List.of(page));
        var publication = UUID.randomUUID();
        var inline = new LobbyRelease(release.releaseId(), LobbyRelease.PUBLICATION_FORMAT, release.movementProfile(),
            release.definition().withCartography(book), release.artifacts(), release.compatibility(),
            release.primaryAdapterPolicy(), release.contentRequirements(), publication, null);
        var inlineBytes = LobbyReleaseCodec.encode(inline);
        var old = LobbyReleaseCodec.decode(release.releaseId(), inlineBytes);
        assertArrayEquals(inlineBytes, old.bytes());
        assertEquals(book, old.release().definition().cartography());

        var archive = new CartographyArchiveRef(CartographyArchiveRef.FORMAT, 331, "1".repeat(64));
        var artifacts = new java.util.ArrayList<>(release.artifacts());
        artifacts.add(LobbyRelease.cartographyArtifact(archive));
        var indexed = new LobbyRelease(release.releaseId(), LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT, release.movementProfile(),
            release.definition(), artifacts, release.compatibility(), release.primaryAdapterPolicy(),
            release.contentRequirements(), publication, archive);
        var bytes = LobbyReleaseCodec.encode(indexed);
        assertEquals(indexed, LobbyReleaseCodec.decode(release.releaseId(), bytes).release());
        var reference = new net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory.Paged(1,
            "inventory/" + "2".repeat(64) + "/root.json", "2".repeat(64), "3".repeat(64), 200_000, 20_000_000,
            false, LobbyRelease.cartographyArtifact(archive));
        var paged = new LobbyRelease(indexed.releaseId(), LobbyRelease.PAGED_INVENTORY_FORMAT, indexed.movementProfile(),
            indexed.definition(), reference, indexed.compatibility(), indexed.primaryAdapterPolicy(),
            indexed.contentRequirements(), publication, archive);
        var pagedBytes = LobbyReleaseCodec.encode(paged);
        var pagedDocument = LobbyReleaseCodec.decode(paged.releaseId(), pagedBytes);
        assertEquals(paged, pagedDocument.release());
        assertTrue(pagedBytes.length < 32_768);
        var invalidInventory = StrictJson.parse(pagedBytes);
        invalidInventory.getAsJsonObject("inventory").addProperty("entries", 2.5);
        assertRejectedUnchanged(invalidInventory.toString());
        invalidInventory = StrictJson.parse(pagedBytes);
        invalidInventory.getAsJsonObject("inventory").addProperty("format", 99);
        assertRejectedUnchanged(invalidInventory.toString());
        var repartitioned = new net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory.Paged(1,
            "inventory/" + "4".repeat(64) + "/root.json", "4".repeat(64), reference.contentSha256(),
            reference.entries(), reference.totalBytes(), false, reference.cartography());
        var equivalent = new LobbyRelease(paged.releaseId(), paged.format(), paged.movementProfile(), paged.definition(),
            repartitioned, paged.compatibility(), paged.primaryAdapterPolicy(), paged.contentRequirements(), publication, archive);
        assertTrue(LobbyReleaseCodec.sameSealedContent(pagedDocument,
            LobbyReleaseCodec.decode(equivalent.releaseId(), LobbyReleaseCodec.encode(equivalent))));
        var changed = StrictJson.parse(bytes);
        changed.getAsJsonObject(CartographyArchiveRef.FIELD).addProperty("bytes", archive.bytes() + 1);
        assertRejectedUnchanged(changed.toString());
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
