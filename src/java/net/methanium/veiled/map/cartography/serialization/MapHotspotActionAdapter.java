package net.methanium.veiled.map.cartography.serialization;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import com.google.gson.*;
import java.lang.reflect.Type;

public final class MapHotspotActionAdapter implements JsonSerializer<MapHotspotAction>, JsonDeserializer<MapHotspotAction> {
    @Override public JsonElement serialize(MapHotspotAction action, Type type, JsonSerializationContext context) {
        JsonObject json = context.serialize(action, action.getClass()).getAsJsonObject();
        switch (action) { case MapHotspotAction.OpenPage ignored -> json.addProperty("type", "open_page"); }
        return json;
    }

    @Override public MapHotspotAction deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
        try {
            JsonObject json = value.getAsJsonObject();
            if (!"open_page".equals(json.get("type").getAsString()) || !json.has("pageId")
                    || !json.has("focus") || json.get("focus").isJsonNull())
                throw new JsonParseException("Invalid page action");
            MapHotspotAction.OpenPage action = context.deserialize(json, MapHotspotAction.OpenPage.class);
            if (!CartographyValidator.validId(action.pageId()) || !CartographyValidator.validPoint(action.focus()))
                throw new JsonParseException("Invalid page action fields");
            return action;
        } catch (RuntimeException failure) {
            throw new JsonParseException("Invalid hotspot action", failure);
        }
    }
}
