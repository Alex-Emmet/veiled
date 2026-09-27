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
    private static final Font.DisplayMode LABEL_MODE = Font.DisplayMode.POLYGON_OFFSET;

    private MapEditorLabelRenderer() {}

    public static void register() {
        LevelRenderEvents.COLLECT_SUBMITS.register(MapEditorLabelRenderer::render);
    }

    private static void render(LevelRenderContext context) {
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;

        for (MapEditorSlotView slot : view.slots()) {
            renderLabel(context, minecraft, "House " + slot.index(), slot.house(), MapEditorIssueStyles.kind(view,
                "playerSlots[" + slot.index() + "].house", EditorMarkerKind.HOUSE));
            renderLabel(context, minecraft, "Seat " + slot.index(), slot.seat(), MapEditorIssueStyles.kind(view,
                "playerSlots[" + slot.index() + "].meetingSeat", EditorMarkerKind.SEAT));
        }
        for (int index = 0; index < view.executionPositions().size(); index++) {
            renderLabel(context, minecraft, "Execution " + index,
                view.executionPositions().get(index), MapEditorIssueStyles.kind(view,
                    "executionPositions[" + index + "]", EditorMarkerKind.EXECUTION));
        }
        renderLabel(context, minecraft, "Day", view.daySpawn(), MapEditorIssueStyles.kind(view,
            "daySpawn", EditorMarkerKind.DAY));
    }

    private static void renderLabel(LevelRenderContext context, Minecraft minecraft,
            String label, MapEditorRegionView region, EditorMarkerKind kind) {
        var camera = context.levelState().cameraRenderState;
        if (!MapEditorMarkerParticles.visible(minecraft, region)
                || camera == null || camera.pos == null) return;

        var pose = context.poseStack();
        pose.pushPose();
        try {
            pose.translate(region.x() - camera.pos.x(), region.y() + region.radius() + 0.35 - camera.pos.y(),
                region.z() - camera.pos.z());
            pose.mulPose(new Matrix4f().rotation(camera.orientation));
            pose.scale(-0.025F, -0.025F, 0.025F);

            var text = Component.literal(label).getVisualOrderText();
            float x = -minecraft.font.width(text) / 2.0F;
            int textColor = 0xFF000000 | EditorMarkerStyle.textColor(kind);
            context.submitNodeCollector().submitText(pose, x, 0.0F, text, false,
                LABEL_MODE, 0xF000F0, textColor, 0x50000000, 0);
        } finally {
            pose.popPose();
        }
    }

}
