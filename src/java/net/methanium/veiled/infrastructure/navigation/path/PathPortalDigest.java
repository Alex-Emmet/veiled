package net.methanium.veiled.infrastructure.navigation.path;

import java.nio.ByteBuffer;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.minecraft.core.BlockPos;

public final class PathPortalDigest {
    public static final String EMPTY = ofPositions(Set.of());

    private PathPortalDigest() {}

    public static String ofPieces(List<CompiledPathPiece> pieces) {
        var portals = new HashSet<BlockPos>();
        for (var piece : pieces) portals.addAll(piece.portals());
        return ofPositions(portals);
    }

    public static String ofPositions(Set<BlockPos> portals) {
        var digest = PackageHashes.sha256Digest();
        var buffer = ByteBuffer.allocate(Long.BYTES);
        portals.stream().sorted().forEach(portal -> digest.update(buffer.clear().putLong(portal.asLong()).flip()));
        return HexFormat.of().formatHex(digest.digest());
    }
}
