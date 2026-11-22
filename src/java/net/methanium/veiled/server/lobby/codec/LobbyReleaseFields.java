package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.server.lobby.LobbyRelease;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

record LobbyReleaseFields(String id, String movement, JsonObject definition, List<LobbyRelease.Artifact> artifacts) {
    private static final String HISTORICAL_MOVEMENT = "standing-player-0.6x1.8-v5";

    record Historical(LobbyReleaseFields envelope, LobbyMapV9Reader.Decoded definition) {}

    static LobbyReleaseFields read(JsonObject object, String expectedId, Set<String> fields) throws IOException {
        if (!object.keySet().equals(fields)) throw new IOException("Invalid lobby release manifest fields");
        String id = string(object, "releaseId");
        if (!id.equals(expectedId)) throw new IOException("Lobby release identity mismatch");

        var artifacts = new ArrayList<LobbyRelease.Artifact>();
        for (var artifact : object.getAsJsonArray("artifacts")) {
            artifacts.add(StrictJson.decode(artifact.getAsJsonObject(), LobbyRelease.Artifact.class));
        }
        return new LobbyReleaseFields(id, string(object, "movementProfile"),
            object.getAsJsonObject("definition"), List.copyOf(artifacts));
    }

    static Historical readHistorical(JsonObject source, String expectedId, Set<String> fields) throws IOException {
        var envelope = read(source, expectedId, fields);
        if (!HISTORICAL_MOVEMENT.equals(envelope.movement())) throw new IOException("Unsupported historical lobby movement");
        return new Historical(envelope, LobbyMapV9Reader.sealed(envelope.definition()));
    }

    static MapCompatibility compatibility(JsonObject object) throws IOException {
        return StrictJson.decode(object.getAsJsonObject("compatibility"), MapCompatibility.class);
    }

    static String string(JsonObject object, String key) throws IOException {
        var value = object.get(key);
        if (value == null || !value.isJsonPrimitive() || !value.getAsJsonPrimitive().isString()) {
            throw new IOException("Invalid " + key);
        }
        return value.getAsString();
    }
}
