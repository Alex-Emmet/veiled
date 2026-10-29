package net.methanium.veiled.map;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.methanium.veiled.map.cartography.MapElement;
import net.methanium.veiled.map.cartography.MapElementAdapter;
import net.methanium.veiled.map.cartography.MapHotspotAction;
import net.methanium.veiled.map.cartography.MapHotspotActionAdapter;
import net.methanium.veiled.map.cartography.MapPoint;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonParseException;

public final class MapJson {
    private MapJson() {}

    public static Gson create() {
        return new GsonBuilder().registerTypeAdapter(MapElement.class, new MapElementAdapter())
            .registerTypeAdapter(PlayArea.class, new PlayAreaAdapter())
            .registerTypeAdapter(net.methanium.veiled.map.cartography.PixelTile.class, new net.methanium.veiled.map.cartography.PixelTileAdapter())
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
            .registerTypeAdapter(MapHotspotAction.class, new MapHotspotActionAdapter())
            .setPrettyPrinting().create();
    }
}
