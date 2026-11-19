package net.methanium.veiled.map.cartography.serialization;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;

import com.google.gson.*;
import java.lang.reflect.Type;

public final class MapElementAdapter implements JsonSerializer<MapElement>, JsonDeserializer<MapElement> {
    @Override public JsonElement serialize(MapElement element, Type type, JsonSerializationContext context) {
        JsonObject json = context.serialize(element, element.getClass()).getAsJsonObject();
        json.addProperty("type", switch (element) {
            case MapElement.Label ignored -> "label";
        });
        return json;
    }

    @Override public MapElement deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
        try {
            JsonObject json = value.getAsJsonObject();
            String kind = json.get("type").getAsString();
            String[] fields = switch (kind) {
                case "label" -> new String[] {"id", "position", "text", "color"};
                default -> throw new JsonParseException("Unknown drawing type: " + kind);
            };
            for (String field : fields) if (!json.has(field) || json.get(field).isJsonNull())
                throw new JsonParseException("Missing drawing field: " + field);
            MapElement element = switch (kind) {
                case "label" -> context.deserialize(json, MapElement.Label.class);
                default -> throw new JsonParseException("Unknown drawing type");
            };
            CartographyValidator.requireValidElement(element);
            return element;
        } catch (RuntimeException failure) {
            throw new JsonParseException("Invalid drawing element", failure);
        }
    }
}
