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

public final class LobbyMapReader {
    private static final Set<String> REQUIRED_FIELDS = Set.of("schemaVersion", "id", "displayName", "worldTemplateId",
        "playArea", "verticalBounds", "playerSlots", "executionPositions", "gameDefaults", "revision", "kind", "spatial");

    private record Wire(int schemaVersion, String id, String displayName, String worldTemplateId,
            PlayArea playArea, VerticalPlayBounds verticalBounds, PositionRegion daySpawn, List<PlayerSlot> playerSlots,
            List<PositionRegion> executionPositions, LobbyMapGameDefaults gameDefaults, long revision,
            PositionRegion meetingArea, CartographyDefinition cartography, long artifactRevision, String kind,
            SpatialMetadata spatial, MapPanoramaRef panorama) {
        MapDefinition runtimeProjection(PathNetworkDefinition paths) {
            return new MapDefinition(MapDefinition.CURRENT_SCHEMA, id, displayName, worldTemplateId, playArea,
                verticalBounds, daySpawn, playerSlots, executionPositions, GameConfigs.standard(), revision, meetingArea,
                cartography, artifactRevision, MapKind.LOBBY, spatial, panorama, paths);
        }
    }

    record Decoded(MapDefinition map, String semantic) {}

    private LobbyMapReader() {}

    public static MapDefinition editable(JsonObject source, PathNetworkDefinition paths) throws IOException {
        return decode(source, paths, false).map();
    }

    static Decoded sealed(JsonObject source) throws IOException {
        return decode(source, PathNetworkDefinition.EMPTY, true);
    }

    private static Decoded decode(JsonObject source, PathNetworkDefinition paths, boolean sealed) throws IOException {
        long schema = StrictJson.integer(source, "schemaVersion");
        boolean historical = schema == MapDefinition.HISTORICAL_SCHEMA;
        if (sealed && !historical) {
            throw new LobbyReleaseCodec.RepublishingRequired("Unsupported sealed lobby map schema");
        }
        if (!historical && schema != MapDefinition.PATH_SOURCE_SCHEMA && schema != MapDefinition.CURRENT_SCHEMA)
            throw new IOException("Unsupported editable lobby map schema");
        if (!source.keySet().containsAll(REQUIRED_FIELDS)
                || REQUIRED_FIELDS.stream().anyMatch(key -> source.get(key).isJsonNull())) {
            throw new IOException("Invalid lobby map fields");
        }
        var input = LobbyMapGameDefaults.normalize(source, historical);
        long revision = StrictJson.integer(input, "revision");
        if (!sealed && !input.has("artifactRevision")) input.addProperty("artifactRevision", revision);
        long artifact = StrictJson.integer(input, "artifactRevision");
        if (artifact > revision || artifact < 0
                || sealed && (revision <= 0 || artifact <= 0 || !input.has("daySpawn"))) {
            throw new IOException("Invalid lobby revisions or spawn");
        }
        var wire = LobbyDefinitionJson.decode(input, Wire.class);
        if (!"LOBBY".equals(wire.kind())) throw new IOException("Invalid lobby kind");
        return new Decoded(wire.runtimeProjection(paths), LobbyDefinitionJson.semantic(input));
    }
}
