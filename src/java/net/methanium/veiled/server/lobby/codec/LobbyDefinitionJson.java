package net.methanium.veiled.server.lobby.codec;

import com.google.gson.Gson;
import com.google.gson.JsonArray;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import com.google.gson.JsonPrimitive;
import net.methanium.veiled.map.persistence.MapJson;

import java.io.IOException;
import java.util.Comparator;

final class LobbyDefinitionJson {
    private static final Gson JSON = MapJson.geometryV1().create();

    private LobbyDefinitionJson() {}

    static <T> T decode(JsonObject source, Class<T> type) throws IOException {
        T decoded = JSON.fromJson(source, type);
        if (!semantic(source).equals(semantic(encode(decoded)))) {
            throw new IOException("Invalid lobby definition fields");
        }
        return decoded;
    }

    static JsonObject encode(Object value) {
        return JSON.toJsonTree(value).getAsJsonObject();
    }

    static String semantic(JsonElement value) {
        return ordered(value).toString();
    }

    private static JsonElement ordered(JsonElement value) {
        if (value instanceof JsonObject object) {
            var sorted = new JsonObject();
            object.entrySet().stream().sorted(Comparator.comparing(java.util.Map.Entry::getKey))
                .forEach(entry -> sorted.add(entry.getKey(), ordered(entry.getValue())));
            return sorted;
        }
        if (value instanceof JsonArray array) {
            var ordered = new JsonArray(array.size());
            array.forEach(entry -> ordered.add(ordered(entry)));
            return ordered;
        }
        if (value instanceof JsonPrimitive primitive && primitive.isNumber()) {
            return new JsonPrimitive(primitive.getAsBigDecimal().stripTrailingZeros());
        }
        return value;
    }
}
