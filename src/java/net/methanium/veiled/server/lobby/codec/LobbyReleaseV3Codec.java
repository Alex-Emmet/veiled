package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.server.lobby.LobbyRelease;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;

public final class LobbyReleaseV3Codec {
    private static final Set<String> FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "artifacts", "compatibility", "primaryAdapterPolicy", "contentRequirements");

    private record Wire(int format, String releaseId, String movementProfile, JsonObject definition,
        List<LobbyRelease.Artifact> artifacts, MapCompatibility compatibility, String primaryAdapterPolicy,
        LobbyContentRequirements contentRequirements) {}

    private LobbyReleaseV3Codec() {}

    public static DecodedLobbyRelease read(String expectedId, JsonObject object) throws IOException {
        var fields = LobbyReleaseFields.read(object, expectedId, FIELDS);
        var definition = LobbyDefinitionJson.decode(fields.definition(), LobbyDefinitionV1.class);
        var compatibility = LobbyReleaseFields.compatibility(object);
        var policy = LobbyReleaseFields.string(object, "primaryAdapterPolicy");
        var requirements = StrictJson.decode(object.getAsJsonObject("contentRequirements"), LobbyContentRequirements.class);
        var map = definition.runtimeProjection();
        var validation = new MapValidationService().validateDefinition(map);
        if (!validation.valid()) throw new IOException("Invalid lobby descriptor: " + validation.issues());

        var release = new LobbyRelease(fields.id(), LobbyRelease.FORMAT, fields.movement(), map, fields.artifacts(),
            compatibility, policy, requirements);
        return new DecodedLobbyRelease(release, new DecodedLobbyRelease.V3(fields.id(), fields.movement(),
            LobbyDefinitionJson.semantic(fields.definition()), compatibility, policy, requirements));
    }

    public static byte[] write(LobbyRelease release) {
        if (release.format() != LobbyRelease.FORMAT) throw new IllegalArgumentException("Only the current lobby format can be sealed");
        var descriptor = LobbyDefinitionJson.encode(LobbyDefinitionV1.fromMap(release.definition()));
        var wire = new Wire(release.format(), release.releaseId(), release.movementProfile(), descriptor,
            release.artifacts(), release.compatibility(), release.primaryAdapterPolicy(), release.contentRequirements());
        return StrictJson.GSON.toJson(wire).getBytes(StandardCharsets.UTF_8);
    }
}
