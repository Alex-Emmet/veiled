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


import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

import io.netty.buffer.Unpooled;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorSlotView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;

class MapEditorViewCodecTest {
    @Test
    void editorViewRoundTripsNullableRegionsAndIssues() {
        MapEditorView original = new MapEditorView(UUID.randomUUID(), 12, 18, "map", "Map", "veiled:editor",
            new MapEditorAreaView(1, 2, 30), new net.methanium.veiled.network.view.cartography.MapEditorVerticalBoundsView(-64, 100),
            new MapEditorRegionView(3, 4, 5, 2),
            List.of(new MapEditorSlotView(0, new MapEditorRegionView(6, 7, 8, 2), null)),
            List.of(new MapEditorRegionView(9, 10, 11, 1)),
            List.of(new MapEditorIssueView(IssueSeverity.WARNING, "map.position.meeting_seat_overlap", "playerSlots[0].house", List.of("1", "2"), "geometry",
                new net.methanium.veiled.map.authoring.target.EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.HOUSE, 0)),
                new MapEditorIssueView(IssueSeverity.ERROR, "map.acoustic.malformed_door", "acoustics.portals",
                    List.of("120", "65", "-38"), "acoustics", null,
                    new net.methanium.veiled.map.validation.IssueLocation(120, 65, -38))),
            new MapEditorRegionView(12, 13, 14, 15, 90, -30), true, true, false,
            java.util.Map.of("morningTicks", "500", "returnHomeTicks", "300"), List.of("Alice", "Bob"), true, "Alice");
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            MapEditorViewCodec.CODEC.encode(buffer, original);
            assertEquals(original, MapEditorViewCodec.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
