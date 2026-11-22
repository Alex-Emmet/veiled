package net.methanium.veiled.server.lobby.selection;

import net.methanium.veiled.config.model.LobbyStability;

import net.methanium.veiled.server.lobby.LobbyReleaseIdentity;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.server.lobby.PublicLobbyConfig;

import java.io.IOException;
import java.io.StringReader;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Optional;
import java.util.Properties;
import java.util.Set;
import java.util.UUID;

final class LobbySelectionCodec {
    private static final Set<String> FIELDS = Set.of("schema", "commitId", "revision", "enabled", "target",
        "stabilityMillis", "legacySourceSha256");

    private LobbySelectionCodec() {}

    static LobbySelectionDocument decode(byte[] bytes) throws IOException {
        var value = StrictJson.parse(bytes);
        long schema = StrictJson.integer(value, "schema");
        if (schema != LobbySelectionDocument.SCHEMA) throw new IOException("Unsupported lobby selection schema " + schema);
        if (!FIELDS.containsAll(value.keySet())) throw new IOException("Unknown lobby selection field");
        try {
            String commit = string(value, "commitId");
            var operation = UUID.fromString(commit);
            if (!operation.toString().equals(commit)) throw new IOException("Invalid lobby selection commit ID");
            var enabled = value.getAsJsonPrimitive("enabled");
            if (enabled == null || !enabled.isBoolean()) throw new IOException("Invalid lobby selection flag");
            return new LobbySelectionDocument((int) schema, operation, StrictJson.integer(value, "revision"),
                enabled.getAsBoolean(), target(value), StrictJson.integer(value, "stabilityMillis"),
                value.has("legacySourceSha256") ? Optional.of(string(value, "legacySourceSha256")) : Optional.empty());
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid lobby selection document", invalid);
        }
    }

    static byte[] encode(LobbySelectionDocument document) {
        var value = new JsonObject();
        value.addProperty("schema", document.schema());
        value.addProperty("commitId", document.commitId().toString());
        value.addProperty("revision", document.revision());
        value.addProperty("enabled", document.enabled());
        value.addProperty("stabilityMillis", document.stabilityMillis());
        document.target().ifPresent(target -> {
            var item = new JsonObject();
            switch (target) {
                case LobbySelectionDocument.Target.Pinned pinned ->
                    item.add("pinned", StrictJson.GSON.toJsonTree(pinned.identity()));
                case LobbySelectionDocument.Target.LegacyId legacy -> item.addProperty("legacyId", legacy.releaseId());
            }
            value.add("target", item);
        });
        document.legacySourceSha256().ifPresent(hash -> value.addProperty("legacySourceSha256", hash));
        return StrictJson.GSON.toJson(value).getBytes(StandardCharsets.UTF_8);
    }

    static PublicLobbyConfig decodeLegacy(byte[] bytes) throws IOException {
        var text = StandardCharsets.UTF_8.newDecoder().decode(ByteBuffer.wrap(bytes));
        var properties = new Properties();
        try {
            properties.load(new StringReader(text.toString()));
            boolean enabled = switch (properties.getProperty("publicLobby.enabled", "false").strip()) {
                case "true" -> true;
                case "false" -> false;
                default -> throw new IOException("Invalid publicLobby.enabled flag");
            };
            return new PublicLobbyConfig(enabled, properties.getProperty("publicLobby.release", ""),
                Long.parseLong(properties.getProperty("publicLobby.stabilityMillis", Long.toString(LobbyStability.DEFAULT_MILLIS))));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid legacy public lobby configuration", invalid);
        }
    }

    private static Optional<LobbySelectionDocument.Target> target(JsonObject value) throws IOException {
        if (!value.has("target")) return Optional.empty();
        var target = value.getAsJsonObject("target");
        if (target.keySet().equals(Set.of("pinned"))) {
            return Optional.of(new LobbySelectionDocument.Target.Pinned(
                StrictJson.decode(target.getAsJsonObject("pinned"), LobbyReleaseIdentity.class)));
        }
        if (target.keySet().equals(Set.of("legacyId"))) {
            return Optional.of(new LobbySelectionDocument.Target.LegacyId(string(target, "legacyId")));
        }
        throw new IOException("Invalid lobby selection target");
    }

    private static String string(JsonObject value, String key) throws IOException {
        var field = value.get(key);
        if (field == null || !field.isJsonPrimitive() || !field.getAsJsonPrimitive().isString()) throw new IOException("Invalid " + key);
        return field.getAsString();
    }
}
