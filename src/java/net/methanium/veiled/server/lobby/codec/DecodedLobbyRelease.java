package net.methanium.veiled.server.lobby.codec;

import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.CartographyArchiveRef;
import net.methanium.veiled.hosting.catalogue.release.LobbyContentRequirements;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.server.lobby.LobbyRelease;

public record DecodedLobbyRelease(LobbyRelease runtime, SealedContent sealedContent) {
    public sealed interface SealedContent permits V1, V2, V3 {}

    record V1(String releaseId, String movement, String definition) implements SealedContent {}
    record V2(String releaseId, String movement, String definition, MapCompatibility compatibility,
        String primaryAdapterPolicy) implements SealedContent {}
    record V3(int format, String releaseId, String movement, String definition, MapCompatibility compatibility,
        String primaryAdapterPolicy, LobbyContentRequirements contentRequirements, UUID publicationId,
        CartographyArchiveRef cartographyArchive) implements SealedContent {}
}
