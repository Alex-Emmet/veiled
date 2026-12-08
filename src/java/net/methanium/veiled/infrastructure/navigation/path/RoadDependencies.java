package net.methanium.veiled.infrastructure.navigation.path;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.security.MessageDigest;
import java.util.Collections;
import java.util.HexFormat;
import java.util.LinkedHashSet;
import java.util.Set;
import net.methanium.veiled.spatial.navigation.path.PathAssetKey;
import net.methanium.veiled.spatial.navigation.path.RoadAssetKey;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.minecraft.core.BlockPos;

final class RoadDependencies {
    private final PathGraphAccess assets;
    private final Set<BlockPos> blocked;
    private final ByteBuffer portalBytes = ByteBuffer.allocate(Long.BYTES);
    private RoadIndex.Descriptor descriptor;
    private RoadAssetKey awaiting;
    private long dependencies, dependencyPage, firstPiece;
    private int dependencyOffset;
    private BlockPos previousDependency;
    private MessageDigest portalDigest;

    RoadDependencies(PathGraphAccess assets, Set<BlockPos> blocked) {
        this.assets = assets;
        this.blocked = blocked;
    }

    RoadAssetKey awaiting() { return awaiting; }

    Set<PathAssetKey> requestedPages(Runnable checkpoint) {
        var requests = new LinkedHashSet<PathAssetKey>();
        requests.add(awaiting);
        long pages = Math.ceilDiv(descriptor.dependencies(), RoadIndex.PORTALS_PER_PAGE);
        for (long next = dependencyPage + 1; next < Math.min(pages, dependencyPage + RoadPages.REQUEST_BATCH_SIZE); next++) {
            RoadPages.requestIfMissing(assets, requests, new RoadAssetKey.Dependencies(descriptor.id(), next), checkpoint);
        }
        return Collections.unmodifiableSet(requests);
    }

    PathPassage.Availability check(RoadIndex.Descriptor road, PathWork work) throws IOException {
        return check(road, 0, work);
    }

    PathPassage.Availability check(RoadIndex.Descriptor road, long start, PathWork work) throws IOException {
        awaiting = null;
        if (!road.equals(descriptor) || start != firstPiece) {
            descriptor = road;
            if (road.dependencies() == 0) return finish(true);
            firstPiece = start;
            dependencies = dependencyPage = 0;
            dependencyOffset = 0;
            previousDependency = null;
            portalDigest = PackageHashes.sha256Digest();
        }
        while (dependencies < road.dependencies()) {
            if (!work.available()) return PathPassage.Availability.INCOMPLETE;
            var key = new RoadAssetKey.Dependencies(road.id(), dependencyPage);
            try (var lease = RoadPages.acquire(assets, key, work.checkpoint())) {
                if (lease == null) {
                    awaiting = key;
                    return PathPassage.Availability.MISSING;
                }
                long remaining = road.dependencies() - dependencyPage * RoadIndex.PORTALS_PER_PAGE;
                if (!(lease.value() instanceof RoadIndex.Dependencies(var positions, var more, var lastPieces))
                        || positions.size() != Math.min(remaining, RoadIndex.PORTALS_PER_PAGE)
                        || more != (remaining > RoadIndex.PORTALS_PER_PAGE)
                        || start > 0 && lastPieces.isEmpty())
                    throw new IOException("Invalid road dependencies: " + key);

                while (dependencyOffset < positions.size() && work.take()) {
                    long last = lastPieces.isEmpty() ? 0 : lastPieces.get(dependencyOffset);
                    if (last >= road.pieces()) throw new IOException("Road dependency is beyond its passage: " + key);
                    var portal = positions.get(dependencyOffset++);
                    if (previousDependency != null && previousDependency.compareTo(portal) >= 0)
                        throw new IOException("Unordered road dependencies: " + key);
                    if (last >= start && blocked.contains(portal)) return finish(false);
                    portalDigest.update(portalBytes.clear().putLong(portal.asLong()).flip());
                    previousDependency = portal;
                    dependencies++;
                }
                if (dependencyOffset < positions.size()) return PathPassage.Availability.INCOMPLETE;
            }
            dependencyPage++;
            dependencyOffset = 0;
        }
        if (!HexFormat.of().formatHex(portalDigest.digest()).equals(road.portalDigest()))
            throw new IOException("Road dependencies do not match the descriptor");
        return finish(true);
    }

    private PathPassage.Availability finish(boolean allowed) {
        descriptor = null;
        portalDigest = null;
        return allowed ? PathPassage.Availability.ALLOWED : PathPassage.Availability.BLOCKED;
    }
}
