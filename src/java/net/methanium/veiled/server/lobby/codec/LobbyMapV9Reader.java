package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.config.model.GameConfigs;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.MapKind;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.geometry.VerticalPlayBounds;
import net.methanium.veiled.map.model.position.PlayerSlot;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.spatial.SpatialMetadata;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.server.lobby.LobbyReleaseCodec;

import java.io.IOException;
import java.util.List;
import java.util.Set;

public final class LobbyMapV9Reader {
    private static final int SCHEMA = 9;
    private static final Set<String> REQUIRED_FIELDS = Set.of("schemaVersion", "id", "displayName", "worldTemplateId",
        "playArea", "verticalBounds", "playerSlots", "executionPositions", "gameDefaults", "revision", "kind", "spatial");

    private record Wire(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, LobbyGameDefaultsV9 gameDefaults, long revision,
            PositionRegion meetingArea, CartographyDefinition cartography, long artifactRevision, String kind,
            SpatialMetadata spatial, MapPanoramaRef panorama) {
        MapDefinition runtimeProjection() {
            return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea,
                verticalBounds, daySpawn, playerSlots, executionPositions, GameConfigs.standard(), revision, meetingArea,
                cartography, artifactRevision, MapKind.LOBBY, spatial, panorama, PathNetworkDefinition.EMPTY);
        }
    }

    record Decoded(MapDefinition map, String semantic) {}

    private LobbyMapV9Reader() {}

    public static MapDefinition editable(JsonObject source) throws IOException {
        return decode(source, false).map();
    }

    static Decoded sealed(JsonObject source) throws IOException {
        return decode(source, true);
    }

    private static Decoded decode(JsonObject source, boolean sealed) throws IOException {
        if (StrictJson.integer(source, "schemaVersion") != SCHEMA) {
            throw new LobbyReleaseCodec.RepublishingRequired("Unsupported sealed lobby map schema");
        }
        if (!source.keySet().containsAll(REQUIRED_FIELDS)
                || REQUIRED_FIELDS.stream().anyMatch(key -> source.get(key).isJsonNull())) {
            throw new IOException("Invalid schema-9 lobby map fields");
        }
        var input = LobbyGameDefaultsV9.normalizePrices(source);
        long revision = StrictJson.integer(input, "revision");
        if (!sealed && !input.has("artifactRevision")) input.addProperty("artifactRevision", revision);
        long artifact = StrictJson.integer(input, "artifactRevision");
        if (artifact > revision || artifact < 0
                || sealed && (revision <= 0 || artifact <= 0 || !input.has("daySpawn"))) {
            throw new IOException("Invalid schema-9 lobby revisions or spawn");
        }
        var wire = LobbyDefinitionJson.decode(input, Wire.class);
        if (!"LOBBY".equals(wire.kind())) throw new IOException("Invalid schema-9 lobby kind");
        return new Decoded(wire.runtimeProjection(), LobbyDefinitionJson.semantic(input));
    }
}
