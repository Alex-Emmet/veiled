package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import java.util.List;
import java.util.UUID;
import net.fabricmc.fabric.api.client.gametest.v1.FabricClientGameTest;
import net.fabricmc.fabric.api.client.gametest.v1.context.ClientGameTestContext;
import net.methanium.veiled.client.screen.cartography.editor.MapEditorScreen;
import net.methanium.veiled.map.validation.IssueSeverity;
import net.methanium.veiled.network.view.cartography.MapEditorAreaView;
import net.methanium.veiled.network.view.cartography.MapEditorIssueView;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorSlotView;
import net.methanium.veiled.network.view.cartography.MapEditorView;

@SuppressWarnings("UnstableApiUsage")
public final class MapEditorVisualizationClientGameTest implements FabricClientGameTest {
    @Override
    public void runTest(ClientGameTestContext context) {
        try (var world = context.worldBuilder().create()) {
            context.waitFor(client -> client.player != null && client.level != null);
            context.runOnClient(client -> {
                var player = client.player;
                double x = player.getX(), y = player.getY(), z = player.getZ() + 4;
                if (!MapEditorMarkers.visible(client, new MapEditorRegionView(x + 100_000, y, z, 1))) {
                    throw new AssertionError("Editor overlays must stay visible beyond the render distance");
                }
                var meeting = new MapEditorRegionView(x, y, z, 5, 0, 0);
                var house = new MapEditorRegionView(x - 2, y, z, 1, 90, 0);
                var seat = new MapEditorRegionView(x + 2, y, z, 1, -90, 15);
                ClientMapEditorState.update(new MapEditorView(UUID.randomUUID(), 12, 12, "Editor render test",
                    client.level.dimension().identifier().toString(), new MapEditorAreaView(x, z, 8),
                    new MapEditorRegionView(x, y, z - 2, 1, 0, 0), List.of(new MapEditorSlotView(0, house, seat),
                        new MapEditorSlotView(1, new MapEditorRegionView(x + 3, y, z + 3, 1, 180, 0),
                            new MapEditorRegionView(x, y, z + 3, 1, 180, 0))),
                    List.of(new MapEditorRegionView(x, y, z + 2, 1, 180, 0)),
                    List.of(new MapEditorIssueView(IssueSeverity.WARNING, "map.world.terrain", "playerSlots[0].meetingSeat", List.of(), "world", null)),
                     meeting, true, true, false));
                ClientMapEditorState.overlay("pairing", true);
                ClientMapEditorState.overlay("order", true);
                player.setYRot(0);
                player.setXRot(40);
            });
            context.waitTicks(8);
            context.takeScreenshot("map-editor-geometry");
            context.setScreen(MapEditorScreen::new);
            context.waitTick();
            context.runOnClient(client -> {
                if (!(client.gui.screen() instanceof MapEditorScreen)) throw new AssertionError("Editor tools did not open");
                if (MapEditorMarkers.markers(ClientMapEditorState.view()).stream().noneMatch(marker -> marker.kind() == EditorMarkerKind.MEETING)) {
                    throw new AssertionError("Meeting boundary is missing from render markers");
                }
            });
            context.takeScreenshot("map-editor-tools");
            context.runOnClient(client -> { client.gui.setScreen(null); ClientMapEditorState.clear(); });
        } finally {
            context.runOnClient(client -> ClientMapEditorState.clear());
        }
        PathEditorClientScenario.run(context);
    }
}
