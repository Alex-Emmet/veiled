package net.methanium.veiled.map;

import com.google.gson.*;
import java.lang.reflect.Type;

/** Existing untagged circle documents remain readable. */
final class PlayAreaAdapter implements JsonSerializer<PlayArea>, JsonDeserializer<PlayArea> {
    @Override public JsonElement serialize(PlayArea area, Type type, JsonSerializationContext context) {
        var json = context.serialize(area, area.getClass()).getAsJsonObject();
        json.addProperty("shape", switch (area) { case CircularPlayArea ignored -> "circle"; case RectangleArea ignored -> "rectangle"; case PolygonArea ignored -> "polygon"; });
        return json;
    }
    @Override public PlayArea deserialize(JsonElement json, Type type, JsonDeserializationContext context) {
        var object = json.getAsJsonObject();
        return switch (object.has("shape") ? object.get("shape").getAsString() : "circle") {
            case "circle" -> context.deserialize(json, CircularPlayArea.class);
            case "rectangle" -> context.deserialize(json, RectangleArea.class);
            case "polygon" -> context.deserialize(json, PolygonArea.class);
            default -> throw new JsonParseException("Unknown play area shape");
        };
    }
}
