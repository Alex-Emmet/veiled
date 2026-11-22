package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.server.lobby.LobbyRelease;

import java.io.IOException;
import java.util.Set;

public final class LobbyReleaseV1Reader {
    private static final Set<String> FIELDS = Set.of("format", "releaseId", "movementProfile", "definition", "artifacts");

    private LobbyReleaseV1Reader() {}

    public static DecodedLobbyRelease read(String expectedId, JsonObject object) throws IOException {
        var historical = LobbyReleaseFields.readHistorical(object, expectedId, FIELDS);
        var fields = historical.envelope();
        var release = new LobbyRelease(fields.id(), LobbyRelease.LEGACY_FORMAT, fields.movement(), historical.definition().map(),
            fields.artifacts());
        return new DecodedLobbyRelease(release,
            new DecodedLobbyRelease.V1(fields.id(), fields.movement(), historical.definition().semantic()));
    }
}
