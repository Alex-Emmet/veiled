package net.methanium.veiled.map.persistence;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import java.lang.reflect.Type;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;

/** Leaves the preference out for normal links, so earlier maps and source packages stay canonical. */
final class PathLinkJsonAdapter implements JsonSerializer<PathLink>, JsonDeserializer<PathLink> {
    @Override
    public JsonElement serialize(PathLink link, Type type, JsonSerializationContext context) {
        var json = new JsonObject();
        json.add("id", context.serialize(link.id()));
        json.add("fromId", context.serialize(link.fromId()));
        json.add("toId", context.serialize(link.toId()));
        json.addProperty("direction", link.direction().name());
        if (link.preference() != PathLink.Preference.NORMAL) json.addProperty("preference", link.preference().name());
        return json;
    }

    @Override
    public PathLink deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
        try {
            var json = value.getAsJsonObject();
            return new PathLink(context.deserialize(json.get("id"), UUID.class), context.deserialize(json.get("fromId"), UUID.class),
                context.deserialize(json.get("toId"), UUID.class),
                PathLink.Direction.valueOf(json.get("direction").getAsString()),
                json.has("preference") ? PathLink.Preference.valueOf(json.get("preference").getAsString())
                    : PathLink.Preference.NORMAL);
        } catch (IllegalArgumentException | IllegalStateException | NullPointerException | UnsupportedOperationException invalid) {
            throw new JsonParseException("Invalid path link", invalid);
        }
    }
}
