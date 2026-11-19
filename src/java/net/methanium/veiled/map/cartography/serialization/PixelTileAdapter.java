package net.methanium.veiled.map.cartography.serialization;

import net.methanium.veiled.map.cartography.raster.*;

import com.google.gson.*;
import java.lang.reflect.Type;
import java.util.Base64;

/** Store RLE bytes as base64, not a JSON number for every byte. */
public final class PixelTileAdapter implements JsonSerializer<PixelTile>, JsonDeserializer<PixelTile> {
    @Override public JsonElement serialize(PixelTile tile, Type type, JsonSerializationContext context) {
        var json = new JsonObject();
        json.addProperty("tileX", tile.tileX()); json.addProperty("tileY", tile.tileY());
        json.addProperty("pixels", Base64.getEncoder().encodeToString(tile.pixels()));
        return json;
    }
    @Override public PixelTile deserialize(JsonElement value, Type type, JsonDeserializationContext context) {
        try {
            var json = value.getAsJsonObject();
            String encoded = json.get("pixels").getAsString();
            if (encoded.length() > PixelTile.CELLS * 8) throw new JsonParseException("Tile too large");
            return new PixelTile(json.get("tileX").getAsInt(), json.get("tileY").getAsInt(), Base64.getDecoder().decode(encoded));
        } catch (RuntimeException failure) { throw new JsonParseException("Invalid pixel tile", failure); }
    }
}
