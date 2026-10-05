package net.methanium.veiled.config.role;

import java.util.Map;

import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;

@JsonAdapter(RoleRuleOverrides.Adapter.class)
public record RoleRuleOverrides(Map<String, String> values) {
    public RoleRuleOverrides { values = Map.copyOf(values); }
    public static RoleRuleOverrides empty() { return new RoleRuleOverrides(Map.of()); }
    public String raw(String id) { return values.get(id); }

    public static final class Adapter extends TypeAdapter<RoleRuleOverrides> {
        @Override public void write(JsonWriter out, RoleRuleOverrides value) throws IOException {
            out.beginObject();
            for (var entry : value.values().entrySet()) out.name(entry.getKey()).value(entry.getValue());
            out.endObject();
        }
        @Override public RoleRuleOverrides read(JsonReader in) throws IOException {
            var values = new java.util.LinkedHashMap<String, String>();
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (in.peek() == JsonToken.NULL) in.nextNull();
                else values.put(key, in.nextString());
            }
            in.endObject();
            return new RoleRuleOverrides(values);
        }
    }
}
