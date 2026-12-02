package net.methanium.veiled.client.editor.navigation;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathDestinationBinding;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import net.methanium.veiled.network.view.cartography.PathSourceRef;
import org.junit.jupiter.api.Test;

final class PathSourceAssemblyTest {
    private final UUID session = UUID.randomUUID();
    private final UUID transfer = UUID.randomUUID();

    @Test
    void markerAndIncidentLinkDeletionBecomeVisibleTogether() {
        var from = new PathPoint(new UUID(0, 1), 0, 64, 0);
        var to = new PathPoint(new UUID(0, 2), 1, 64, 0);
        var link = new PathLink(new UUID(0, 3), from.id(), to.id(), PathLink.Direction.BOTH);
        var base = new PathNetworkDefinition(List.of(from, to), List.of(link));
        var target = base.withoutPoint(from.id());
        var assembly = new PathSourceAssembly(new PathSourceRef(2, target), base);
        var first = PathSourceRows.encode(List.of(new PathSourceRows.Change(new PathSourceRows.Point(from), true)));
        var last = PathSourceRows.encode(List.of(new PathSourceRows.Change(new PathSourceRows.Link(link), true)));
        var digest = PackageHashes.sha256Digest();
        digest.update(first);
        digest.update(last);

        assertNull(assembly.accept(new PathSourceProtocol.Page(session, transfer, 2, 1, 0, "", first)));
        assertEquals(base.links(), List.of(link));
        var completed = assembly.accept(new PathSourceProtocol.Page(session, transfer, 2, 1, 1,
            HexFormat.of().formatHex(digest.digest()), last));
        assertEquals(target, completed);
    }

    @Test
    void removingTheFinalApprovalLeavesTheExplicitPolicyInTheNextRevision() {
        var object = UUID.randomUUID();
        var point = UUID.randomUUID();
        var target = new DestinationKey("0".repeat(64));
        var previous = new PathDestinationBinding(target, List.of(point), object);
        var empty = new PathDestinationBinding(target, List.of(), object);
        var base = PathNetworkDefinition.EMPTY.editBinding(null, previous);
        var expected = base.editBinding(previous, empty);
        var assembly = new PathSourceAssembly(new PathSourceRef(2, expected), base);
        var rows = List.of(new PathSourceRows.Change(new PathSourceRows.Approval(object.toString(), point), true));
        var bytes = PathSourceRows.encode(rows);
        var digest = HexFormat.of().formatHex(PackageHashes.sha256Digest().digest(bytes));

        var result = assembly.accept(new PathSourceProtocol.Page(session, transfer, 2, 1, 0, digest, bytes));
        assertEquals(expected, result);
        assertEquals(true, result.hasAuthoredIntent());
    }

    @Test
    void aBadCompletionDigestAndOversizedDescriptorCannotInstallSource() {
        var point = new PathPoint(new UUID(0, 1), 0, 64, 0);
        var target = PathNetworkDefinition.EMPTY.addPoint(point);
        var assembly = new PathSourceAssembly(new PathSourceRef(2, target), null);
        var bytes = PathSourceRows.encode(List.of(new PathSourceRows.Change(new PathSourceRows.Point(point), false)));
        var corrupt = new PathSourceProtocol.Page(session, transfer, 2, -1, 0, "0".repeat(64), bytes);

        assertThrows(IllegalArgumentException.class, () -> assembly.accept(corrupt));
        assertThrows(PathSourceAssembly.BudgetExceeded.class,
            () -> new PathSourceAssembly(new PathSourceRef(2, Long.MAX_VALUE, 0, 0), null));
    }
}
