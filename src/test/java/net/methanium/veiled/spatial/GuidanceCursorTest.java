package net.methanium.veiled.spatial;

import static org.junit.jupiter.api.Assertions.*;
import io.netty.buffer.Unpooled;
import java.util.Optional;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.network.payload.spatial.GuidancePayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

final class GuidanceCursorTest {
    @Test void clearKeepsTombstoneAndNewAttachmentHasIndependentRevisions() {
        var context = new SpatialContextCursor();
        var id = SpatialContextId.create();
        var view = new SpatialContextView(id, SpatialContextKind.PUBLIC_LOBBY, "world", "lobby", 1, 1);
        context.accept(new SpatialContextUpdate(1, Optional.of(view)));
        var guidance = new GuidanceCursor();
        var destination = new PositionRegion(0, 64, 0, 0, 0, 1).target();
        var target = new GuidanceTarget(id, "reference", 1, destination);
        var assignment = new GuidanceUpdate(id, 1, 1, Optional.of(target));
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, guidance.accept(context, assignment));
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, guidance.accept(context, new GuidanceUpdate(id, 1, 2, Optional.empty())));
        assertEquals(SpatialContextCursor.Acceptance.STALE, guidance.accept(context, assignment));
        assertTrue(guidance.target().isEmpty());
        context.accept(new SpatialContextUpdate(2, Optional.of(view)));
        assertEquals(SpatialContextCursor.Acceptance.STALE, guidance.accept(context, assignment));
        var reattached = new GuidanceUpdate(id, 2, 1, Optional.of(target));
        assertEquals(SpatialContextCursor.Acceptance.CHANGED, guidance.accept(context, reattached));
        assertEquals(SpatialContextCursor.Acceptance.DUPLICATE, guidance.accept(context, reattached));
        assertEquals(SpatialContextCursor.Acceptance.CONFLICT, guidance.accept(context, new GuidanceUpdate(id, 2, 1, Optional.empty())));
        assertEquals(Optional.of(target), guidance.target());
    }

    @Test void localSeatGuidanceKeepsItsDeliveryPolicyAndSeatGeometry() {
        var id = SpatialContextId.create();
        var seat = new PositionRegion(2, 64, 3, 0, 0, 1).target();
        var local = new GuidanceTarget(id, "MEETING.MEETING_SEAT", 2, seat, true);
        var payload = new GuidancePayload(new GuidanceUpdate(id, 1, 2, Optional.of(local)));
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            GuidancePayload.CODEC.encode(buffer, payload);
            assertEquals(payload, GuidancePayload.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }

    @Test void mismatchedTargetCannotEnterEnvelope() {
        var id = SpatialContextId.create();
        var target = new GuidanceTarget(id, "reference", 1, new PositionRegion(0, 64, 0, 0, 0, 1).target());
        assertThrows(IllegalArgumentException.class, () -> new GuidanceUpdate(id, 1, 2, Optional.of(target)));
        assertThrows(IllegalArgumentException.class, () -> new GuidanceUpdate(SpatialContextId.create(), 1, 1, Optional.of(target)));
    }
}
