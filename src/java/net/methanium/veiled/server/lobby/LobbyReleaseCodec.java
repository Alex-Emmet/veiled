package net.methanium.veiled.server.lobby;

import net.methanium.veiled.server.lobby.inventory.LobbyArtifactInventory;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.json.StrictJson;
import net.methanium.veiled.server.lobby.codec.DecodedLobbyRelease;
import net.methanium.veiled.server.lobby.codec.LobbyReleaseV1Reader;
import net.methanium.veiled.server.lobby.codec.LobbyReleaseV2Reader;
import net.methanium.veiled.server.lobby.codec.LobbyReleaseContentCodec;

import java.io.IOException;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;

public final class LobbyReleaseCodec {
    public static final int MAX_BYTES = 16 * 1024 * 1024;

    private LobbyReleaseCodec() {}

    public static sealed class InvalidManifest extends IOException permits RepublishingRequired {
        InvalidManifest(String message, Throwable cause) {
            super(message, cause);
        }
    }

    public static final class RepublishingRequired extends InvalidManifest {
        public RepublishingRequired(String message) {
            super(message + ". Republish the lobby with supported artifacts.", null);
        }
    }

    public static final class Document {
        private final byte[] bytes;
        private final DecodedLobbyRelease decoded;
        private final LobbyReleaseIdentity identity;

        private Document(byte[] bytes, DecodedLobbyRelease decoded) {
            this.bytes = bytes;
            this.decoded = decoded;
            var release = decoded.runtime();
            var map = release.definition();
            var digest = HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(bytes));
            identity = new LobbyReleaseIdentity(release.releaseId(), map.worldTemplateId(), map.revision(),
                map.artifactRevision(), digest);
        }

        public byte[] bytes() { return bytes.clone(); }
        public int encodedLength() { return bytes.length; }
        public LobbyRelease release() { return decoded.runtime(); }
        public LobbyReleaseIdentity identity() { return identity; }
    }

    public static Document decode(String expectedId, byte[] input) throws IOException {
        if (input.length > MAX_BYTES) throw new InvalidManifest("Lobby release metadata is too large", null);
        byte[] bytes = input.clone();
        try {
            var object = StrictJson.parse(bytes);
            long format = StrictJson.integer(object, "format");
            if (format != (int) format) throw new RepublishingRequired("Unsupported lobby release format " + format);
            var decoded = switch ((int) format) {
                case LobbyRelease.LEGACY_FORMAT -> LobbyReleaseV1Reader.read(expectedId, object);
                case LobbyRelease.HOST_FORMAT -> LobbyReleaseV2Reader.read(expectedId, object);
                case LobbyRelease.CONTENT_FORMAT -> LobbyReleaseContentCodec.readV3(expectedId, object);
                case LobbyRelease.PATH_SOURCE_FORMAT -> LobbyReleaseContentCodec.readV4(expectedId, object);
                case LobbyRelease.BOUND_PATH_SOURCE_FORMAT -> LobbyReleaseContentCodec.readV5(expectedId, object);
                case LobbyRelease.PUBLICATION_FORMAT -> LobbyReleaseContentCodec.readV6(expectedId, object);
                case LobbyRelease.PAGED_INVENTORY_FORMAT -> LobbyReleaseContentCodec.readV8(expectedId, object);
                case LobbyRelease.CARTOGRAPHY_ARCHIVE_FORMAT -> LobbyReleaseContentCodec.readV7(expectedId, object);
                default -> throw new RepublishingRequired("Unsupported lobby release format " + format);
            };
            return new Document(bytes, decoded);
        } catch (InvalidManifest failure) {
            throw failure;
        } catch (IOException | RuntimeException failure) {
            throw new InvalidManifest("Invalid lobby release metadata: " + failure.getMessage(), failure);
        }
    }

    static byte[] encode(LobbyRelease release) {
        return LobbyReleaseContentCodec.write(release);
    }

    static boolean sameSealedContent(Document stored, Document requested) {
        return stored.decoded.sealedContent().equals(requested.decoded.sealedContent())
            && sameInventory(stored.release().inventory(), requested.release().inventory());
    }

    private static boolean sameInventory(LobbyArtifactInventory left,
            LobbyArtifactInventory right) {
        if (left instanceof LobbyArtifactInventory.Paged a
                && right instanceof LobbyArtifactInventory.Paged b)
            return a.contentSha256().equals(b.contentSha256()) && a.entries() == b.entries() && a.totalBytes() == b.totalBytes();
        if (left instanceof LobbyArtifactInventory.Inline a
                && right instanceof LobbyArtifactInventory.Inline b)
            return byPath(a.rows()).equals(byPath(b.rows()));
        return false;
    }

    private static HashMap<String, LobbyRelease.Artifact> byPath(List<LobbyRelease.Artifact> artifacts) {
        var byPath = new HashMap<String, LobbyRelease.Artifact>();
        for (var artifact : artifacts) byPath.put(artifact.path(), artifact);
        return byPath;
    }
}
