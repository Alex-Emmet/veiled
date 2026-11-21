package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.*;
import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.function.Consumer;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.model.geometry.CircularPlayArea;
import net.methanium.veiled.map.model.geometry.PolygonArea;
import net.methanium.veiled.map.model.geometry.RectangleArea;
import net.methanium.veiled.network.boundary.BoundaryCodecs;
import net.methanium.veiled.position.boundary.BoundaryLimits;
import net.methanium.veiled.position.boundary.BoundaryReason;
import net.methanium.veiled.position.boundary.BoundarySnapshot;
import net.methanium.veiled.position.boundary.BoundaryVolume;
import net.methanium.veiled.position.boundary.VerticalPolicy;
import net.methanium.veiled.spatial.BoundaryUpdate;
import net.methanium.veiled.spatial.SpatialContextId;
import net.minecraft.network.FriendlyByteBuf;
import org.junit.jupiter.api.Test;

final class BoundaryCodecsTest {
    private static final SpatialContextId CONTEXT = SpatialContextId.create();

    private static FriendlyByteBuf buffer() { return new FriendlyByteBuf(Unpooled.buffer()); }

    private static BoundaryUpdate roundTrip(BoundaryUpdate update) {
        var buffer = buffer();
        BoundaryCodecs.writeUpdate(buffer, update);
        var decoded = BoundaryCodecs.readUpdate(buffer);
        assertEquals(0, buffer.readableBytes());
        return decoded;
    }

    private static FriendlyByteBuf envelope(Consumer<FriendlyByteBuf> volumes) {
        var buffer = buffer();
        buffer.writeUUID(CONTEXT.value());
        buffer.writeVarLong(1);
        buffer.writeVarLong(1);
        volumes.accept(buffer);
        return buffer;
    }

    private static void volume(FriendlyByteBuf buffer, String id, BoundaryReason reason, int shape) {
        buffer.writeUtf(id);
        buffer.writeByte(reason.wireTag());
        buffer.writeByte(shape);
    }

    @Test void everyShapeAndPolicyRoundTripsInCanonicalOrder() {
        var polygon = new PolygonArea(List.of(new MapPoint(0, 0), new MapPoint(4, 0), new MapPoint(4, 2), new MapPoint(2, 2),
            new MapPoint(2, 4), new MapPoint(0, 4)));
        var update = new BoundaryUpdate(CONTEXT, 3, 9, new BoundarySnapshot(List.of(
            new BoundaryVolume("seat", BoundaryReason.SEAT, new CircularPlayArea(1, 2, 3), new VerticalPolicy.RecoveryBand(60, 66)),
            new BoundaryVolume("map", BoundaryReason.MAP, polygon, new VerticalPolicy.Unbounded()),
            new BoundaryVolume("meeting", BoundaryReason.MEETING, new RectangleArea(-5, -5, 5, 5), new VerticalPolicy.Unbounded()))));
        var decoded = roundTrip(update);
        assertEquals(update, decoded);
        assertEquals(List.of("map", "meeting", "seat"), decoded.snapshot().volumes().stream().map(BoundaryVolume::id).toList());
    }

    @Test void emptySnapshotIsPreservedAsAnExplicitState() {
        assertEquals(BoundarySnapshot.EMPTY, roundTrip(new BoundaryUpdate(CONTEXT, 1, 1, BoundarySnapshot.EMPTY)).snapshot());
    }

    @Test void untrustedCountsAreRejectedBeforeAllocation() {
        var tooMany = envelope(buffer -> buffer.writeVarInt(BoundaryLimits.MAX_VOLUMES + 1));
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.readUpdate(tooMany));
        var hugePolygon = envelope(buffer -> {
            buffer.writeVarInt(1);
            volume(buffer, "map", BoundaryReason.MAP, 2);
            buffer.writeVarInt(Integer.MAX_VALUE);
        });
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.readUpdate(hugePolygon));
    }

    @Test void unknownTagsNonFiniteValuesAndDuplicateIdsAreRejected() {
        var unknownShape = envelope(buffer -> {
            buffer.writeVarInt(1);
            volume(buffer, "map", BoundaryReason.MAP, 9);
        });
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.readUpdate(unknownShape));
        var nonFinite = envelope(buffer -> {
            buffer.writeVarInt(1);
            volume(buffer, "seat", BoundaryReason.SEAT, 0);
            buffer.writeDouble(Double.NaN);
            buffer.writeDouble(0);
            buffer.writeDouble(1);
        });
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.readUpdate(nonFinite));
        var duplicate = envelope(buffer -> {
            buffer.writeVarInt(2);
            for (int index = 0; index < 2; index++) {
                volume(buffer, "seat", BoundaryReason.SEAT, 0);
                buffer.writeDouble(0);
                buffer.writeDouble(0);
                buffer.writeDouble(1);
                buffer.writeByte(0);
            }
        });
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.readUpdate(duplicate));
    }

    @Test void solidBandsAreRejectedBecauseCollisionImplementsOnlyRecoveryBands() {
        var solid = new BoundaryUpdate(CONTEXT, 1, 1, new BoundarySnapshot(List.of(new BoundaryVolume("seat", BoundaryReason.SEAT,
            new CircularPlayArea(0, 0, 1), new VerticalPolicy.SolidBand(0, 2)))));
        assertThrows(IllegalArgumentException.class, () -> BoundaryCodecs.writeUpdate(buffer(), solid));
    }
}
