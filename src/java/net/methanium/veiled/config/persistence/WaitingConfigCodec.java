package net.methanium.veiled.config.persistence;

import com.google.gson.Gson;
import com.google.gson.GsonBuilder;
import com.google.gson.JsonElement;
import com.google.gson.JsonObject;
import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.Set;
import java.util.UUID;
import net.methanium.veiled.config.json.ExactIntegers;
import net.methanium.veiled.config.json.ShopPricePolicyJson;
import net.methanium.veiled.config.model.LocatorBarMode;
import net.methanium.veiled.config.model.WaitingConfig;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;

final class WaitingConfigCodec {
    static final int MAX_BYTES = 1024 * 1024;
    static final Gson GSON = ShopPricePolicyJson.configure(ExactIntegers.configure(new GsonBuilder()))
        .serializeNulls().setPrettyPrinting().create();
    private static final Set<String> DOCUMENT_FIELDS = Set.of("schema", "commitId", "revision", "config",
        "operationId", "operationDigest");
    private static final Set<String> CONFIG_FIELDS = Set.of("mapId", "roster", "gameOverrides");

    private WaitingConfigCodec() {}

    static byte[] encode(WaitingConfigurationDocument document) {
        return GSON.toJson(document).getBytes(StandardCharsets.UTF_8);
    }

    static WaitingConfigurationDocument decode(byte[] bytes) throws IOException {
        return decode(StrictJson.parse(bytes));
    }

    static WaitingConfigurationDocument decode(JsonObject json) throws IOException {
        long schema = StrictJson.integer(json, "schema");
        if (schema != WaitingConfigurationDocument.CURRENT_SCHEMA) {
            throw new IOException("Unsupported waiting configuration schema " + schema);
        }
        if (!json.keySet().equals(DOCUMENT_FIELDS)) throw new IOException("Invalid waiting configuration document fields");

        var config = object(json, "config");
        if (!config.keySet().equals(CONFIG_FIELDS)) throw new IOException("Invalid waiting configuration fields");
        nullableString(config, "mapId");
        var roster = object(config, "roster");
        nullableString(roster, "sourcePresetId");
        var automatic = roster.get("automaticallyAdapt");
        if (automatic == null || !automatic.isJsonPrimitive() || !automatic.getAsJsonPrimitive().isBoolean()) {
            throw new IOException("Expected boolean for automaticallyAdapt");
        }

        var configuration = object(roster, "configuration");
        var counts = object(configuration, "publicCounts");
        for (String field : Set.of("villagers", "burdeners", "accomplices", "instigators", "neutrals")) {
            StrictJson.integer(counts, field);
        }
        var roles = configuration.get("possibleRoleIds");
        if (roles == null || !roles.isJsonArray()) throw new IOException("Expected array of possible role IDs");
        for (var role : roles.getAsJsonArray()) {
            if (!isString(role)) throw new IOException("Expected string role ID");
        }
        validateLocatorBarMode(object(config, "gameOverrides"));

        try {
            return new WaitingConfigurationDocument((int) schema, uuid(json, "commitId"),
                StrictJson.integer(json, "revision"), GSON.fromJson(config, WaitingConfig.class),
                uuid(json, "operationId"), nullableString(json, "operationDigest"));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid waiting configuration", invalid);
        }
    }

    static void validateLocatorBarMode(JsonObject config) throws IOException {
        if (!config.has("locatorBarMode")) return;
        String mode = nullableString(config, "locatorBarMode");
        if (mode == null) return;

        try {
            LocatorBarMode.valueOf(mode);
        } catch (IllegalArgumentException invalid) {
            throw new IOException("Unknown locator bar mode", invalid);
        }
    }

    static JsonObject object(JsonObject json, String name) throws IOException {
        var value = json.get(name);
        if (value == null || !value.isJsonObject()) throw new IOException("Expected object for " + name);
        return value.getAsJsonObject();
    }

    static String nullableString(JsonObject json, String name) throws IOException {
        var value = json.get(name);
        if (value == null) throw new IOException("Missing " + name);
        if (value.isJsonNull()) return null;
        if (!isString(value)) throw new IOException("Expected string for " + name);
        return value.getAsString();
    }

    private static boolean isString(JsonElement value) {
        return value.isJsonPrimitive() && value.getAsJsonPrimitive().isString();
    }

    private static UUID uuid(JsonObject json, String name) throws IOException {
        String text = nullableString(json, name);
        if (text == null) return null;
        UUID value = UUID.fromString(text);
        if (!value.toString().equals(text)) throw new IOException("Expected canonical UUID for " + name);
        return value;
    }
}
