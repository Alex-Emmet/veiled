package net.methanium.veiled.network;

import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import static org.junit.jupiter.api.Assertions.*;
import java.util.List;
import io.netty.buffer.Unpooled;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.network.payload.gameplay.feedback.ActionResultPayload;
import net.methanium.veiled.network.payload.gameplay.feedback.DiagnosticIssuePayload;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class ActionResultPayloadTest {
    @Test void roundTripsMultipleIssuesAndOptionalCoordinates() {
        var payload = new ActionResultPayload("save_map", false, "error.veiled.operation.publish_map", List.of("village"),
            "error.veiled.map.compilation_invalid", List.of(), List.of(
                new DiagnosticIssuePayload("validation.veiled.map.acoustic.ambiguous_entrance", List.of("120", "65", "-38"),
                    "acoustics.portals", new IssueLocation(120, 65, -38)),
                new DiagnosticIssuePayload("validation.veiled.map.acoustic.house_anchor_missing", List.of("2"), "player_slots[2]", null)));
        assertRoundTrip(payload);
    }

    @Test void oversizeReportHasExplicitTruncationAndStillRoundTrips() {
        var issue = new DiagnosticIssuePayload("validation.veiled.map.acoustic.house_anchor_missing", List.of("2"), "acoustics", null);
        var payload = new ActionResultPayload("save_map", false, "error.veiled.operation.publish_map", List.of("village"),
            "error.veiled.map.compilation_invalid", List.of(), java.util.Collections.nCopies(1000, issue));
        assertEquals(ActionResultPayload.MAX_ISSUES, payload.details().size());
        assertEquals("error.veiled.diagnostics.truncated", payload.details().getLast().translationKey());
        assertEquals(List.of("937"), payload.details().getLast().arguments());
        assertRoundTrip(payload);
    }

    @Test void textBudgetIsIndependentOfIssueCount() {
        var issue = new DiagnosticIssuePayload("test", List.of("x".repeat(2000)), "acoustics", null);
        var payload = new ActionResultPayload("save", false, "operation", List.of(), "summary", List.of(),
            java.util.Collections.nCopies(30, issue));
        assertTrue(payload.details().size() < 30);
        assertEquals("error.veiled.diagnostics.truncated", payload.details().getLast().translationKey());
        assertRoundTrip(payload);
    }

    @Test void rejectsUnboundedWireIssueCount() {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            buffer.writeUtf("save"); buffer.writeBoolean(false); buffer.writeUtf("operation"); buffer.writeVarInt(0);
            buffer.writeUtf("summary"); buffer.writeVarInt(0); buffer.writeVarInt(Integer.MAX_VALUE);
            assertThrows(IllegalArgumentException.class, () -> ActionResultPayload.CODEC.decode(buffer));
        } finally { buffer.release(); }
    }

    private static void assertRoundTrip(ActionResultPayload payload) {
        var buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            ActionResultPayload.CODEC.encode(buffer, payload);
            assertEquals(payload, ActionResultPayload.CODEC.decode(buffer));
            assertEquals(0, buffer.readableBytes());
        } finally { buffer.release(); }
    }
}
