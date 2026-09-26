package net.methanium.veiled.client;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.methanium.veiled.network.view.MapEditorRegionView;
import net.methanium.veiled.network.view.MapEditorSlotView;
import net.methanium.veiled.network.view.MapEditorView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;
import org.joml.Matrix4f;

public final class MapEditorLabelRenderer {
    private MapEditorLabelRenderer() {}

    public static void register() {
        LevelRenderEvents.END_MAIN.register(MapEditorLabelRenderer::render);
    }

    private static void render(LevelRenderContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;

        for (MapEditorSlotView slot : view.slots()) {
            renderLabel(context, minecraft, "House " + slot.index(), slot.house(), hasError(view,
                "playerSlots[" + slot.index() + "].house") ? EditorMarkerKind.INVALID : EditorMarkerKind.HOUSE);
            renderLabel(context, minecraft, "Seat " + slot.index(), slot.seat(), hasError(view,
                "playerSlots[" + slot.index() + "].meetingSeat") ? EditorMarkerKind.INVALID : EditorMarkerKind.SEAT);
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            renderLabel(context, minecraft, "Execution " + index,
                view.executionPositions().get(index), hasError(view, "executionPositions[" + index + "]")
                    ? EditorMarkerKind.INVALID : EditorMarkerKind.EXECUTION);
        }
        renderLabel(context, minecraft, "Day", view.daySpawn(), hasError(view, "daySpawn")
            ? EditorMarkerKind.INVALID : EditorMarkerKind.DAY);
    }

    private static void renderLabel(LevelRenderContext context, Minecraft minecraft,
            String label, MapEditorRegionView region, EditorMarkerKind kind) {
        if (region == null) return;
        var camera = context.levelState().cameraRenderState;
        if (camera == null || camera.pos == null) return;

        var pose = context.poseStack();
        pose.pushPose();
        pose.translate(region.x() - camera.pos.x(), region.y() + region.radius() + 0.35 - camera.pos.y(),
            region.z() - camera.pos.z());
        pose.mulPose(new Matrix4f().rotation(camera.orientation));
        pose.scale(-0.025F, -0.025F, 0.025F);

        var text = Component.literal(label).getVisualOrderText();
        float x = -minecraft.font.width(text) / 2.0F;
        context.submitNodeCollector().submitText(pose, x, 0.0F, text, false,
            Font.DisplayMode.SEE_THROUGH, 0xF000F0, 0x50000000, 0,
            EditorMarkerStyle.textColor(kind));
        pose.popPose();
    }

    private static boolean hasError(MapEditorView view, String path) {
        return view.issues().stream().anyMatch(issue -> issue.severity()
            == net.methanium.veiled.map.validation.IssueSeverity.ERROR && issue.path().equals(path));
    }
}
