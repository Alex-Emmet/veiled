package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;

import io.netty.buffer.Unpooled;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Optional;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapIds;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.MapJson;
import net.methanium.veiled.map.persistence.MapStore;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.network.payload.spatial.LobbyDestinationsPayload;
import net.methanium.veiled.network.payload.spatial.SpatialContextPayload;
import net.methanium.veiled.network.view.LobbyDestinationView;
import net.methanium.veiled.spatial.SpatialContextId;
import net.methanium.veiled.spatial.SpatialContextKind;
import net.methanium.veiled.spatial.SpatialContextUpdate;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

final class MapIdSpatialContractTest {
    @TempDir Path root;
    private final RegistryFriendlyByteBuf wire = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);

    @AfterEach
    void releaseWire() {
        wire.release();
    }

    @Test
    void longestAcceptedMapIdRoundTripsThroughSpatialPayloads() {
        var map = lobby("_" + "a".repeat(MapIds.MAX_LENGTH - 1));
        assertTrue(new MapValidationService().validateDefinition(map).valid());
        var view = spatialView(map);
        roundTrip(SpatialContextPayload.CODEC, new SpatialContextPayload(new SpatialContextUpdate(1, Optional.of(view))));
        var mixed = new SpatialContextView(view.id(), view.kind(), view.dimension(), view.mapId(), 7, 6, 3);
        roundTrip(SpatialContextPayload.CODEC, new SpatialContextPayload(new SpatialContextUpdate(2, Optional.of(mixed))));
        roundTrip(LobbyDestinationsPayload.CODEC, new LobbyDestinationsPayload(view.id().value(), 1, map.id(), map.revision(),
            List.of(new LobbyDestinationView("arrival", "lobby.destination.arrival"))));
    }

    @Test
    void unsupportedHistoricalIdRemainsDiagnosableWithoutAdmission() throws Exception {
        var map = lobby("a".repeat(MapIds.MAX_LENGTH + 1));
        var path = root.resolve(map.id()).resolve("map.json");
        Files.createDirectories(path.getParent());
        Files.writeString(path, MapJson.create().toJson(map));
        byte[] original = Files.readAllBytes(path);

        var store = new MapStore(root);
        var loaded = store.loadAll();
        assertTrue(loaded.current().isEmpty());
        assertEquals(map.id(), loaded.problems().getFirst().parsed().id());
        assertArrayEquals(original, Files.readAllBytes(path));
        assertEquals(1, store.persistedIdentities(map.id()).size());
        assertThrows(IllegalArgumentException.class, () -> store.persistedDefinitions(map.id()));
        assertThrows(IllegalArgumentException.class, () -> spatialView(map));
    }

    private static SpatialContextView spatialView(MapDefinition map) {
        return new SpatialContextView(SpatialContextId.create(), SpatialContextKind.PUBLIC_LOBBY,
            "minecraft:overworld", map.id(), map.revision(), map.artifactRevision());
    }

    private static MapDefinition lobby(String id) {
        return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, "Lobby", "template",
            new CircularPlayArea(0, 0, 32), new VerticalPlayBounds(0, 128),
            new PositionRegion(0, 64, 0, 0, 0, 1), List.of(), List.of(), GameConfigs.standard(), 1,
            null, null, 1, MapKind.LOBBY, SpatialMetadata.EMPTY);
    }

    private <T> void roundTrip(StreamCodec<RegistryFriendlyByteBuf, T> codec, T payload) {
        codec.encode(wire, payload);
        assertEquals(payload, codec.decode(wire));
        assertEquals(0, wire.readableBytes());
        wire.clear();
    }
}
