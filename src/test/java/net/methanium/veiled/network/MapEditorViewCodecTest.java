package net.methanium.veiled.network;

import static org.junit.jupiter.api.Assertions.assertEquals;

import io.netty.buffer.Unpooled;
import java.util.List;
import java.util.UUID;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.map.navigation.PathPoint;
import net.methanium.veiled.map.validation.IssueLocation;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.map.validation.PathIssueSubject;
import net.methanium.veiled.network.codec.cartography.MapEditorViewCodec;
import net.methanium.veiled.network.view.cartography.CartographyEditorSummary;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorSlotView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.core.RegistryAccess;
import net.minecraft.network.RegistryFriendlyByteBuf;
import org.junit.jupiter.api.Test;

class MapEditorViewCodecTest {
    @Test
    void editorViewRoundTripsNullableRegionsAndPathIssues() {
        var from = new PathPoint(UUID.randomUUID(), 2.75, 55.5, 7);
        var to = new PathPoint(UUID.randomUUID(), 2.25, 55.5, 9);
        var link = new PathLink(UUID.randomUUID(), from.id(), to.id(), PathLink.Direction.FORWARD);
        var paths = new PathNetworkDefinition(List.of(from, to), List.of(link));

        var source = new net.methanium.veiled.network.view.cartography.PathSourceRef(3, paths);
        MapEditorView original = new MapEditorView(UUID.randomUUID(), 12, 18, "map", "Map", "veiled:editor",
            new MapEditorAreaView(1, 2, 30), new net.methanium.veiled.network.view.cartography.MapEditorVerticalBoundsView(-64, 100),
            new MapEditorRegionView(3, 4, 5, 2),
            List.of(new MapEditorSlotView(0, new MapEditorRegionView(6, 7, 8, 2), null)),
            List.of(new MapEditorRegionView(9, 10, 11, 1)),
            List.of(new MapEditorIssueView(IssueSeverity.WARNING, "map.position.meeting_seat_overlap", "playerSlots[0].house", List.of("1", "2"), "geometry",
                new net.methanium.veiled.map.authoring.target.EditorTarget(net.methanium.veiled.map.authoring.target.EditorTargetKind.HOUSE, 0)),
                new MapEditorIssueView(IssueSeverity.ERROR, "map.acoustic.malformed_door", "acoustics.portals",
                    List.of("120", "65", "-38"), "acoustics", null,
                    new IssueLocation(120, 65, -38)),
                new MapEditorIssueView(IssueSeverity.ERROR, "map.navigation.path.blocked", "paths.links",
                    List.of(), "navigation", null, new IssueLocation(2, 55, 8), null, new PathIssueSubject.Link(link.id())),
                new MapEditorIssueView(IssueSeverity.ERROR, "map.paths.required_route_unreachable", "paths.requirement",
                    List.of(), "navigation", null, null, null, new PathIssueSubject.Requirement(UUID.randomUUID(), UUID.randomUUID()))),
            new MapEditorRegionView(12, 13, 14, 15, 90, -30), true, true, false,
            java.util.Map.of("morningTicks", "500", "returnHomeTicks", "300"), List.of("Alice", "Bob"), true, "Alice",
            CartographyEditorSummary.unavailable(), net.methanium.veiled.map.model.MapKind.MATCH,
            net.methanium.veiled.map.spatial.SpatialMetadata.EMPTY, null,
            net.methanium.veiled.map.authoring.diagnostic.EditorValidationEvidence.EMPTY, null, source);
        assertEquals(source, original.issuePage(UUID.randomUUID(), 0).pathSource());
        RegistryFriendlyByteBuf buffer = new RegistryFriendlyByteBuf(Unpooled.buffer(), RegistryAccess.EMPTY);
        try {
            MapEditorViewCodec.CODEC.encode(buffer, original);
            assertEquals(original, MapEditorViewCodec.CODEC.decode(buffer));
        } finally {
            buffer.release();
        }
    }
}
