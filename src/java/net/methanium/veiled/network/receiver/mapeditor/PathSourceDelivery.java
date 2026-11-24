package net.methanium.veiled.network.receiver.mapeditor;

import java.util.ArrayList;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;

final class PathSourceDelivery {
    private final PathSourceProtocol.Request start;
    private final long base;
    private final PathSourceRows.Cursor before;
    private final PathSourceRows.Cursor after;
    private final java.security.MessageDigest digest = PackageHashes.sha256Digest();
    private PathSourceRows.Row previous;
    private PathSourceRows.Row next;
    private PathSourceProtocol.Page last;
    private int nextSequence;

    PathSourceDelivery(PathSourceProtocol.Request start, PathNetworkDefinition current, PathNetworkDefinition baseSource) {
        this.start = start;
        base = baseSource == null ? -1 : start.base();
        before = baseSource == null ? null : new PathSourceRows.Cursor(baseSource);
        after = new PathSourceRows.Cursor(current);
        previous = before == null ? null : before.next();
        next = after.next();
    }

    boolean matches(PathSourceProtocol.Request request) {
        return start.session().equals(request.session()) && start.transfer().equals(request.transfer())
            && start.revision() == request.revision() && start.base() == request.base();
    }

    PathSourceProtocol.Page page(int sequence) {
        if (last != null && sequence == last.sequence()) return last;
        if (sequence != nextSequence || last != null && !last.completionDigest().isEmpty()) return null;

        var changes = new ArrayList<PathSourceRows.Change>();
        for (int i = 0; i < PathSourceProtocol.CHUNK_ROWS && (previous != null || next != null); i++) {
            int order = previous == null ? 1 : next == null ? -1 : PathSourceRows.compare(previous, next);
            if (order < 0) {
                changes.add(new PathSourceRows.Change(previous, true));
                previous = before.next();
            } else if (order > 0) {
                changes.add(new PathSourceRows.Change(next, false));
                next = after.next();
            } else {
                if (!previous.equals(next)) changes.add(new PathSourceRows.Change(next, false));
                previous = before.next();
                next = after.next();
            }
        }
        byte[] body = PathSourceRows.encode(changes);
        digest.update(body);
        String completion = previous == null && next == null ? HexFormat.of().formatHex(digest.digest()) : "";
        last = new PathSourceProtocol.Page(start.session(), start.transfer(), start.revision(), base, sequence, completion, body);
        nextSequence++;
        return last;
    }
}
