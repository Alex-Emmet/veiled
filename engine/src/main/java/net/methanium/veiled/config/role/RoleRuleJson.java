package net.methanium.veiled.config.role;

import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import java.io.IOException;
import java.util.LinkedHashMap;
import java.util.Map;

final class RoleRuleJson {
    private RoleRuleJson() {}

    static Map<String, String> read(JsonReader in) throws IOException {
        var values = new LinkedHashMap<String, String>();
        in.beginObject();
        while (in.hasNext()) {
            String key = in.nextName();
            if (in.peek() == JsonToken.NULL) in.nextNull();
            else values.put(key, in.nextString());
        }
        in.endObject();
        return values;
    }
}
