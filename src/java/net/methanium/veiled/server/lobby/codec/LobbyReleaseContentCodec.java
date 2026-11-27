package net.methanium.veiled.server.lobby.codec;

import com.google.gson.JsonObject;
import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.publication.MapValidationService;
import net.methanium.veiled.server.lobby.LobbyRelease;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Set;
import java.util.UUID;

public final class LobbyReleaseContentCodec {
    private static final Set<String> FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "artifacts", "compatibility", "primaryAdapterPolicy", "contentRequirements");
    private static final Set<String> PUBLICATION_FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "artifacts", "compatibility", "primaryAdapterPolicy", "contentRequirements", "publicationId");
    private static final Set<String> ARCHIVE_FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "artifacts", "compatibility", "primaryAdapterPolicy", "contentRequirements", "publicationId", CartographyArchiveRef.FIELD);

    private static final Set<String> PAGED_FIELDS = Set.of("format", "releaseId", "movementProfile", "definition",
        "inventory", "compatibility", "primaryAdapterPolicy", "contentRequirements", "publicationId", CartographyArchiveRef.FIELD);

    private record Wire(int format, String releaseId, String movementProfile, JsonObject definition,
        List<LobbyRelease.Artifact> artifacts, MapCompatibility compatibility, String primaryAdapterPolicy,
        LobbyContentRequirements contentRequirements, UUID publicationId, CartographyArchiveRef cartographyArchive) {}

    private LobbyReleaseContentCodec() {}

    public static MapDefinition projection(MapDefinition definition) {
        return LobbyDefinitionV3.fromMap(definition).runtimeProjection();
    }

    public static DecodedLobbyRelease readV3(String expectedId, JsonObject object) throws IOException {
        return read(expectedId, object, LobbyRelease.CONTENT_FORMAT);
    }

    public static DecodedLobbyRelease readV4(String expectedId, JsonObject object) throws IOException {
        return read(expectedId, object, LobbyRelease.PATH_SOURCE_FORMAT);
    }

    public static DecodedLobbyRelease readV5(String expectedId, JsonObject object) throws IOException {
        return read(expectedId, object, LobbyRelease.BOUND_PATH_SOURCE_FORMAT);
    }

    public static DecodedLobbyRelease readV6(String expectedId, JsonObject object) throws IOException {
        return read(expectedId, object, LobbyRelease.PUBLICATION_FORMAT);
    }

    public static DecodedLobbyRelease readV7(String expectedId, JsonObject object) throws IOException {
        return read(expectedId, object, LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT);
    }

    public static DecodedLobbyRelease readV8(String expectedId, JsonObject object) throws IOException {
        if (!object.keySet().equals(PAGED_FIELDS) && !object.keySet().equals(PAGED_FIELDS.stream()
                .filter(field -> !field.equals(CartographyArchiveRef.FIELD)).collect(java.util.stream.Collectors.toSet())))
            throw new IOException("Invalid paged lobby release fields");
        var descriptor = object.getAsJsonObject("inventory");
        var allowed = Set.of("format", "locator", "rootSha256", "contentSha256", "entries", "totalBytes", "pinnedNavigation", "cartography");
        if (!allowed.containsAll(descriptor.keySet())) throw new IOException("Unknown lobby inventory reference field");
        var navigation = descriptor.get("pinnedNavigation");
        if (navigation == null || !navigation.isJsonPrimitive() || !navigation.getAsJsonPrimitive().isBoolean())
            throw new IOException("Invalid lobby inventory capability");
        var member = descriptor.get("cartography");
        if (StrictJson.integer(descriptor, "format") != 1) throw new IOException("Unsupported lobby inventory format");
        var inventory = new LobbyArtifactInventory.Paged(1, LobbyReleaseFields.string(descriptor, "locator"),
            LobbyReleaseFields.string(descriptor, "rootSha256"), LobbyReleaseFields.string(descriptor, "contentSha256"),
            StrictJson.integer(descriptor, "entries"), StrictJson.integer(descriptor, "totalBytes"), navigation.getAsBoolean(),
            member == null || member.isJsonNull() ? null : StrictJson.decode(member.getAsJsonObject(), LobbyRelease.Artifact.class));
        if (StrictJson.integer(object, "format") != LobbyRelease.PAGED_INVENTORY_FORMAT
                || !LobbyReleaseFields.string(object, "releaseId").equals(expectedId))
            throw new IOException("Invalid paged lobby release identity");
        var definition = object.getAsJsonObject("definition");
        var map = LobbyDefinitionJson.decode(definition, LobbyDefinitionV3.class).runtimeProjection();
        var validation = new MapValidationService().validateDefinition(map);
        if (!validation.valid()) throw new IOException("Invalid lobby descriptor: " + validation.issues());
        var archive = object.get(CartographyArchiveRef.FIELD);
        var cartography = archive == null ? null : StrictJson.decode(archive.getAsJsonObject(), CartographyArchiveRef.class);
        var release = new LobbyRelease(expectedId, LobbyRelease.PAGED_INVENTORY_FORMAT,
            LobbyReleaseFields.string(object, "movementProfile"), map, inventory, LobbyReleaseFields.compatibility(object),
            LobbyReleaseFields.string(object, "primaryAdapterPolicy"),
            StrictJson.decode(object.getAsJsonObject("contentRequirements"), LobbyContentRequirements.class),
            UUID.fromString(LobbyReleaseFields.string(object, "publicationId")), cartography);
        return new DecodedLobbyRelease(release, new DecodedLobbyRelease.V3(release.format(), release.releaseId(),
            release.movementProfile(), LobbyDefinitionJson.semantic(object.getAsJsonObject("definition")), release.compatibility(),
            release.primaryAdapterPolicy(), release.contentRequirements(), release.publicationId(), cartography));
    }

    private static DecodedLobbyRelease read(String expectedId, JsonObject object, int format) throws IOException {
        if (StrictJson.integer(object, "format") != format) throw new IOException("Unexpected lobby release format");
        boolean publication = format >= LobbyRelease.PUBLICATION_FORMAT;
        boolean archive = format == LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT && object.has(CartographyArchiveRef.FIELD);
        var fields = LobbyReleaseFields.read(object, expectedId, archive ? ARCHIVE_FIELDS : publication ? PUBLICATION_FIELDS : FIELDS);
        UUID publicationId = publication ? UUID.fromString(LobbyReleaseFields.string(object, "publicationId")) : null;
        var cartography = archive ? StrictJson.decode(object.getAsJsonObject(CartographyArchiveRef.FIELD), CartographyArchiveRef.class) : null;
        var map = switch (format) {
            case LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT, LobbyRelease.PUBLICATION_FORMAT, LobbyRelease.BOUND_PATH_SOURCE_FORMAT ->
                LobbyDefinitionJson.decode(fields.definition(), LobbyDefinitionV3.class).runtimeProjection();
            case LobbyRelease.PATH_SOURCE_FORMAT -> LobbyDefinitionJson.decode(fields.definition(), LobbyDefinitionV2.class).runtimeProjection();
            default -> LobbyDefinitionJson.decode(fields.definition(), LobbyDefinitionV1.class).runtimeProjection();
        };
        var compatibility = LobbyReleaseFields.compatibility(object);
        var policy = LobbyReleaseFields.string(object, "primaryAdapterPolicy");
        var requirements = StrictJson.decode(object.getAsJsonObject("contentRequirements"), LobbyContentRequirements.class);
        var validation = new MapValidationService().validateDefinition(map);
        if (!validation.valid()) throw new IOException("Invalid lobby descriptor: " + validation.issues());

        var release = new LobbyRelease(fields.id(), format, fields.movement(), map, fields.artifacts(),
            compatibility, policy, requirements, publicationId, cartography);
        return new DecodedLobbyRelease(release, new DecodedLobbyRelease.V3(release.format(), fields.id(), fields.movement(),
            LobbyDefinitionJson.semantic(fields.definition()), compatibility, policy, requirements, publicationId, cartography));
    }

    public static byte[] write(LobbyRelease release) {
        if (release.format() < LobbyRelease.BOUND_PATH_SOURCE_FORMAT)
            throw new IllegalArgumentException("Unsupported lobby seal format");
        var descriptor = LobbyDefinitionJson.encode(LobbyDefinitionV3.fromMap(release.definition()));
        if (release.inventory() instanceof LobbyArtifactInventory.Paged paged) {
            var wire = StrictJson.GSON.toJsonTree(release).getAsJsonObject();
            wire.add("definition", descriptor);
            wire.add("inventory", StrictJson.GSON.toJsonTree(paged));
            return StrictJson.GSON.toJson(wire).getBytes(StandardCharsets.UTF_8);
        }
        var wire = new Wire(release.format(), release.releaseId(), release.movementProfile(), descriptor,
            release.artifacts(), release.compatibility(), release.primaryAdapterPolicy(), release.contentRequirements(),
            release.publicationId(), release.cartographyArchive());
        return StrictJson.GSON.toJson(wire).getBytes(StandardCharsets.UTF_8);
    }
}
