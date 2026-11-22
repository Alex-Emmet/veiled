package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.server.lobby.LobbyRelease;

import java.io.IOException;
import java.util.Set;

public final class LobbyReleaseV2Reader {
    private static final Set<String> FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "artifacts", "compatibility", "primaryAdapterPolicy");

    private LobbyReleaseV2Reader() {}

    public static DecodedLobbyRelease read(String expectedId, JsonObject object) throws IOException {
        var historical = LobbyReleaseFields.readHistorical(object, expectedId, FIELDS);
        var compatibility = LobbyReleaseFields.compatibility(object);
        var policy = LobbyReleaseFields.string(object, "primaryAdapterPolicy");
        var fields = historical.envelope();
        var release = new LobbyRelease(fields.id(), LobbyRelease.HOST_FORMAT, fields.movement(), historical.definition().map(),
            fields.artifacts(), compatibility, policy, null);
        return new DecodedLobbyRelease(release,
            new DecodedLobbyRelease.V2(fields.id(), fields.movement(), historical.definition().semantic(), compatibility, policy));
    }
}
