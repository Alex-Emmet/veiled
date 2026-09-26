package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.event.lifecycle.v1.ClientTickEvents;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorSlotView;
import net.methanium.veiled.network.view.MapEditorView;
import net.minecraft.client.Minecraft;

public final class MapEditorMarkerParticles {
    private static final int EMIT_INTERVAL_TICKS = 5;
    private static int tick;

    private MapEditorMarkerParticles() {}

    public static void register() {
        ClientTickEvents.END_CLIENT_TICK.register(MapEditorMarkerParticles::onTick);
    }

    private static void onTick(Minecraft minecraft) {
        if (++tick % EMIT_INTERVAL_TICKS != 0 || minecraft.player == null || minecraft.level == null) return;
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;

        if (view.playArea() != null) {
            CircleMarkerParticles.emit(minecraft.level, view.playArea().centerX(),
                minecraft.player.getY() + 0.1, view.playArea().centerZ(), view.playArea().radius(),
                EditorMarkerStyle.particle(EditorMarkerKind.PLAY_AREA));
        }
        for (MapEditorSlotView slot : view.slots()) {
            emit(minecraft, slot.house(), hasError(view, "playerSlots[" + slot.index() + "].house")
                ? EditorMarkerKind.INVALID : EditorMarkerKind.HOUSE);
            emit(minecraft, slot.seat(), hasError(view, "playerSlots[" + slot.index() + "].meetingSeat")
                ? EditorMarkerKind.INVALID : EditorMarkerKind.SEAT);
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            emit(minecraft, view.executionPositions().get(index), hasError(view, "executionPositions[" + index + "]")
                ? EditorMarkerKind.INVALID : EditorMarkerKind.EXECUTION);
        }
        emit(minecraft, view.daySpawn(), hasError(view, "daySpawn")
            ? EditorMarkerKind.INVALID : EditorMarkerKind.DAY);
    }

    private static void emit(Minecraft minecraft, MapEditorRegionView region, EditorMarkerKind kind) {
        if (region == null) return;
        CircleMarkerParticles.emit(minecraft.level, region.x(), region.y() + 0.1, region.z(),
            region.radius(), EditorMarkerStyle.particle(kind));
    }

    private static boolean hasError(MapEditorView view, String path) {
        return view.issues().stream().anyMatch(issue -> issue.severity()
            == net.methanium.veiled.map.validation.IssueSeverity.ERROR && issue.path().equals(path));
    }
}
