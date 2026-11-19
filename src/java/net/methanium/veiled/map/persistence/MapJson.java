package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.serialization.*;

import net.methanium.veiled.map.model.geometry.PlayArea;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.serialization.MapElementAdapter;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.serialization.MapHotspotActionAdapter;
import net.methanium.veiled.map.cartography.model.MapPoint;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializer;
import net.methanium.veiled.game.items.economy.ShopPricePolicy;

public final class MapJson {
    private MapJson() {}

    public static Gson create() {
        return net.methanium.veiled.config.json.ExactIntegers.configure(new GsonBuilder()).registerTypeAdapter(net.methanium.veiled.map.model.position.PositionRegion.class, new PositionRegionJsonAdapter())
            .registerTypeAdapter(MapElement.class, new MapElementAdapter())
            .registerTypeAdapter(net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef.class,
                (JsonDeserializer<net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef>) (json, type, context) -> {
                    try {
                        return net.methanium.veiled.hosting.catalogue.json.StrictJson.decode(json.getAsJsonObject(),
                            net.methanium.veiled.hosting.catalogue.release.MapPanoramaRef.class);
                    } catch (java.io.IOException | IllegalStateException invalid) {
                        throw new JsonParseException("Invalid panorama reference", invalid);
                    }
                })
            .registerTypeAdapter(PlayArea.class, new PlayAreaAdapter())
            .registerTypeAdapter(net.methanium.veiled.map.cartography.raster.PixelTile.class, new net.methanium.veiled.map.cartography.serialization.PixelTileAdapter())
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
            .registerTypeAdapter(ShopPricePolicy.class, (JsonSerializer<ShopPricePolicy>) (policy, type, context) -> {
                var json = context.serialize(policy, policy.getClass()).getAsJsonObject();
                json.addProperty("type", policy instanceof ShopPricePolicy.Fixed ? "fixed" : "daily_range");
                return json;
            })
            .registerTypeAdapter(ShopPricePolicy.class, (JsonDeserializer<ShopPricePolicy>) (json, type, context) -> {
                var value = json.getAsJsonObject();
                if (!value.has("type") && value.has("amount")) {
                    return context.deserialize(value, ShopPricePolicy.Fixed.class);
                }
                if (!value.has("type") && value.has("base")) {
                    return context.deserialize(value, ShopPricePolicy.DailyRange.class);
                }
                if (!value.has("type") || !value.get("type").isJsonPrimitive()) {
                    throw new JsonParseException("Missing shop price policy type");
                }
                return switch (value.get("type").getAsString()) {
                    case "fixed" -> context.deserialize(value, ShopPricePolicy.Fixed.class);
                    case "daily_range" -> context.deserialize(value, ShopPricePolicy.DailyRange.class);
                    default -> throw new JsonParseException("Unknown shop price policy");
                };
            })
            .setPrettyPrinting().create();
    }
}
