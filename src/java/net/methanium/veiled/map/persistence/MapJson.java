package net.methanium.veiled.map.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonParseException;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.config.json.ShopPricePolicyJson;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.serialization.MapElementAdapter;
import net.methanium.veiled.map.cartography.serialization.MapHotspotActionAdapter;
import net.methanium.veiled.map.cartography.serialization.PixelTileAdapter;
import net.methanium.veiled.map.model.geometry.PlayArea;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathPoint;

import java.io.IOException;

public final class MapJson {
    private MapJson() {}

    public static Gson create() {
        return ShopPricePolicyJson.configure(geometryV1()).setPrettyPrinting().create();
    }

    public static GsonBuilder geometryV1() {
        return ExactIntegers.configure(new GsonBuilder())
            .registerTypeAdapter(PositionRegion.class, new PositionRegionJsonAdapter())
            .registerTypeAdapter(MapElement.class, new MapElementAdapter())
            .registerTypeAdapter(MapPanoramaRef.class,
                (JsonDeserializer<MapPanoramaRef>) (json, type, context) -> {
                    try {
                        return StrictJson.decode(json.getAsJsonObject(), MapPanoramaRef.class);
                    } catch (IOException | IllegalStateException invalid) {
                        throw new JsonParseException("Invalid panorama reference", invalid);
                    }
                })
            .registerTypeAdapter(PathPoint.class, (JsonDeserializer<PathPoint>) (json, type, context) -> {
                var point = json.getAsJsonObject();
                for (String coordinate : java.util.List.of("x", "y", "z")) {
                    if (!point.has(coordinate) || !point.get(coordinate).isJsonPrimitive()
                            || !point.getAsJsonPrimitive(coordinate).isNumber()) {
                        throw new JsonParseException("Missing or invalid path coordinate " + coordinate);
                    }
                }
                return new PathPoint(context.deserialize(point.get("id"), java.util.UUID.class),
                    point.get("x").getAsDouble(), point.get("y").getAsDouble(), point.get("z").getAsDouble());
            })
            .registerTypeAdapter(PathLink.class, new PathLinkJsonAdapter())
            .registerTypeAdapter(PlayArea.class, new PlayAreaAdapter())
            .registerTypeAdapter(PixelTile.class, new PixelTileAdapter())
            .registerTypeAdapter(MapPoint.class, (JsonDeserializer<MapPoint>) (json, type, context) -> {
                var point = json.getAsJsonObject();
                if (!point.has("x") || !point.has("y") || !point.get("x").isJsonPrimitive() || !point.get("y").isJsonPrimitive()
                        || !point.getAsJsonPrimitive("x").isNumber() || !point.getAsJsonPrimitive("y").isNumber())
                    throw new JsonParseException("Missing point coordinates");
                var value = new MapPoint(point.get("x").getAsDouble(), point.get("y").getAsDouble());
                // World-region footprints also use points and can be far beyond the canvas dimensions.
                if (!Double.isFinite(value.x()) || !Double.isFinite(value.y())) throw new JsonParseException("Invalid point coordinates");
                return value;
            })
            .registerTypeAdapter(MapHotspotAction.class, new MapHotspotActionAdapter());
    }
}
