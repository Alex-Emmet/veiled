package net.methanium.veiled.client.editor;

import net.methanium.veiled.client.*;

import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.methanium.veiled.network.view.cartography.MapEditorRegionView;
import net.methanium.veiled.network.view.cartography.MapEditorView;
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
        if(net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture.view()!=null)return;
        Minecraft minecraft = Minecraft.getInstance();
        if (minecraft.level == null) return;
        MapEditorView view = ClientMapEditorState.view();
        if (view == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) return;

        var focus = MapEditorMarkers.focused(minecraft, view);
        if (ClientMapEditorState.overlay("day")) for (var location : view.spatial().locations()) {
            var target = location.target();
            renderLabel(context, minecraft, Component.translatable(location.labelKey()).append(" [" + location.id() + "]"),
                new MapEditorRegionView(target.x(), target.y(), target.z(), target.radius()), EditorMarkerKind.DAY, .025F);
        }
        if (ClientMapEditorState.overlay("play-area")) for (var volume : view.spatial().triggerVolumes())
            renderLabel(context, minecraft, Component.literal(volume.id()), new MapEditorRegionView(
                (volume.minX() + volume.maxX()) / 2, volume.maxY(), (volume.minZ() + volume.maxZ()) / 2, 1), EditorMarkerKind.DAY, .025F);
        for (var marker : MapEditorMarkers.markers(view)) {
            if (!ClientMapEditorState.overlay(marker.overlay())) continue;
            var region = marker.region();
            var kind = ClientMapEditorState.overlay("issues") ? MapEditorIssueStyles.kind(view, marker.target(), marker.kind()) : marker.kind();
            renderLabel(context, minecraft, marker.label(), region, kind, 0.025F);
            if (marker.equals(focus) || marker.target().equals(ClientMapEditorState.selectedTarget())) {
                Component detail = Component.translatable("hud.veiled.map_editor.marker_detail", marker.label(),
                    String.format(java.util.Locale.ROOT, "%.1f", region.radius()),
                    String.format(java.util.Locale.ROOT, "%.0f", region.yaw()));
                renderLabel(context, minecraft, detail,
                    new MapEditorRegionView(region.x(), region.y() + 0.45, region.z(), region.radius()), kind, 0.012F);
            }
        }
    }

    private static void renderLabel(LevelRenderContext context, Minecraft minecraft,
            Component label, MapEditorRegionView region, EditorMarkerKind kind, float scale) {
        var camera = context.levelState().cameraRenderState;
        if (camera == null || camera.pos == null) return;

        var pose = context.poseStack();
        pose.pushPose();
        try {
            pose.translate(region.x() - camera.pos.x(), region.y() + 0.35 - camera.pos.y(),
                region.z() - camera.pos.z());
            pose.mulPose(new Matrix4f().rotation(camera.orientation));
            pose.scale(scale, -scale, scale);

            var text = label.getVisualOrderText();
            float x = -minecraft.font.width(text) / 2.0F;
            int textColor = 0xFF000000 | EditorMarkerStyle.textColor(kind);
            context.submitNodeCollector().submitText(pose, x, 0.0F, text, false,
                LABEL_MODE, 0xF000F0, textColor, 0x50000000, 0);
        } finally {
            pose.popPose();
        }
    }

}
