package net.methanium.veiled.config.role;

import java.util.LinkedHashMap;
import java.util.Map;

import com.google.gson.TypeAdapter;
import com.google.gson.annotations.JsonAdapter;
import com.google.gson.stream.JsonReader;
import com.google.gson.stream.JsonToken;
import com.google.gson.stream.JsonWriter;
import java.io.IOException;

@JsonAdapter(RoleRuleConfig.Adapter.class)
public record RoleRuleConfig(Map<String, String> values) {
    public RoleRuleConfig { values = Map.copyOf(values); }
    public static RoleRuleConfig empty() { return new RoleRuleConfig(Map.of()); }
    public String raw(String id) { return values.get(id); }
    public RoleRuleConfig with(String id, String value) {
        var updated = new LinkedHashMap<>(values);
        updated.put(id, value);
        return new RoleRuleConfig(updated);
    }

    public static final class Adapter extends TypeAdapter<RoleRuleConfig> {
        @Override public void write(JsonWriter out, RoleRuleConfig value) throws IOException {
            out.beginObject();
            for (var entry : value.values().entrySet()) {
                out.name(entry.getKey()).value(entry.getValue());
            }
            out.endObject();
        }
        @Override public RoleRuleConfig read(JsonReader in) throws IOException {
            var values = new LinkedHashMap<String, String>();
            in.beginObject();
            while (in.hasNext()) {
                String key = in.nextName();
                if (in.peek() == JsonToken.NULL) in.nextNull();
                else values.put(key, in.nextString());
            }
            in.endObject();
            return new RoleRuleConfig(values);
        }
    }
}
