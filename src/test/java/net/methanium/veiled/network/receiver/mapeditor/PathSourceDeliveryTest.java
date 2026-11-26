package net.methanium.veiled.network.receiver.mapeditor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;
import java.util.stream.IntStream;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.network.codec.cartography.PathSourceRows;
import net.methanium.veiled.network.payload.cartography.PathSourceProtocol;
import org.junit.jupiter.api.Test;

final class PathSourceDeliveryTest {
    @Test
    void pagesOneBindingAcrossBoundedRecordsAndReplaysTheLastResponse() {
        var destination = new DestinationKey("0".repeat(64));
        var approvals = IntStream.range(0, PathSourceProtocol.CHUNK_ROWS + 1).mapToObj(index -> new UUID(0, index)).toList();
        var source = PathNetworkDefinition.EMPTY.setBinding(destination, approvals);
        var request = new PathSourceProtocol.Request(UUID.randomUUID(), UUID.randomUUID(), 5, -1, 0);
        var delivery = new PathSourceDelivery(request, source, null);

        assertNull(delivery.page(1));
        var first = delivery.page(0);
        assertTrue(first.completionDigest().isEmpty());
        assertTrue(first.bytes().length <= PathSourceProtocol.CHUNK_BYTES);
        assertEquals(PathSourceProtocol.CHUNK_ROWS, PathSourceRows.decode(first.bytes()).size());
        assertSame(first, delivery.page(0));

        var last = delivery.page(1);
        assertEquals(64, last.completionDigest().length());
        assertEquals(approvals.subList(PathSourceProtocol.CHUNK_ROWS - 1, approvals.size()).stream()
            .map(point -> new PathSourceRows.Change(new PathSourceRows.Approval(destination.digest(), point), false)).toList(),
            PathSourceRows.decode(last.bytes()));
        assertNull(delivery.page(2));
    }
}
