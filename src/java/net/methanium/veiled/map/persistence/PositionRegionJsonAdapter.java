package net.methanium.veiled.map.persistence;

import net.methanium.veiled.map.model.position.PositionAnchor;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.model.position.PositionTarget;

import com.google.gson.JsonDeserializationContext;
import com.google.gson.JsonDeserializer;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonSerializationContext;
import com.google.gson.JsonSerializer;
import java.lang.reflect.Type;

/** Keeps existing map and save-recovery files readable while separating anchors from movement geometry. */
public final class PositionRegionJsonAdapter implements JsonSerializer<PositionRegion>, JsonDeserializer<PositionRegion> {
    @Override
    public JsonElement serialize(PositionRegion region, Type type, JsonSerializationContext context) {
        JsonObject json = new JsonObject();
        json.addProperty("x", region.x());
        json.addProperty("y", region.y());
        json.addProperty("z", region.z());
        json.addProperty("yaw", region.yaw());
        json.addProperty("pitch", region.pitch());
        json.addProperty("radius", region.radius());
        json.addProperty("verticalTolerance", region.target().verticalTolerance());
        if (region.objectId() != null) json.addProperty("objectId", region.objectId().toString());
        return json;
    }

    @Override
    public PositionRegion deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
        JsonObject json = value.getAsJsonObject();
        PositionAnchor anchor = context.deserialize(value, PositionAnchor.class);
        return new PositionRegion(new PositionTarget(anchor, json.get("radius").getAsDouble(),
            json.has("verticalTolerance") ? json.get("verticalTolerance").getAsDouble() : 2.0),
            json.has("objectId") ? java.util.UUID.fromString(json.get("objectId").getAsString()) : null);
    }
}
