package net.methanium.veiled.client.editor;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.*;

import com.mojang.blaze3d.vertex.PoseStack;
import com.mojang.blaze3d.vertex.VertexConsumer;
import java.util.ArrayList;
import java.util.List;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderContext;
import net.fabricmc.fabric.api.client.rendering.v1.level.LevelRenderEvents;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.rendertype.RenderTypes;
import net.minecraft.world.phys.Vec3;

public final class MapEditorGeometryRenderer {
    public record Line(Vec3 a, Vec3 b, int color, float width) {}
    private record GeometryKey(net.methanium.veiled.network.view.cartography.MapEditorView view, int overlays,
            net.methanium.veiled.map.authoring.target.EditorTarget focus, net.methanium.veiled.map.authoring.target.EditorTarget selection,
            net.methanium.veiled.map.validation.IssueLocation issue, double playAreaY) {}
    private static final List<String> OVERLAYS = List.of("day", "meeting", "houses", "seats", "execution",
        "issues", "play-area", "pairing", "order");
    private static final net.methanium.veiled.position.boundary.BoundaryCompiler boundaries =
        new net.methanium.veiled.position.boundary.BoundaryCompiler();
    private static GeometryKey cachedKey;
    private static List<Line> cachedGeometry = List.of();

    private MapEditorGeometryRenderer() {}

    public static void register() { LevelRenderEvents.COLLECT_SUBMITS.register(MapEditorGeometryRenderer::render); }

    private static void render(LevelRenderContext context) {
        if(net.methanium.veiled.client.panorama.minecraft.MinecraftPanoramaCapture.view()!=null)return;
        Minecraft minecraft = Minecraft.getInstance();
        var view = ClientMapEditorState.view();
        var camera = context.levelState().cameraRenderState;
        if (minecraft.level == null || minecraft.player == null || view == null || camera == null
                || camera.pos == null || !minecraft.level.dimension().identifier().toString().equals(view.levelId())) {
            cachedKey = null;
            cachedGeometry = List.of();
            return;
        }
        var focus = MapEditorMarkers.focused(minecraft, view);
        int overlays = 0;
        for (int index = 0; index < OVERLAYS.size(); index++) {
            if (ClientMapEditorState.overlay(OVERLAYS.get(index))) overlays |= 1 << index;
        }
        var key = new GeometryKey(view, overlays, focus == null ? null : focus.target(),
            ClientMapEditorState.selectedTarget(), ClientMapEditorState.issueLocation(),
            ClientMapEditorState.overlay("play-area") && view.playArea() != null ? minecraft.player.getY() : 0);
        if (!key.equals(cachedKey)) {
            cachedGeometry = buildGeometry(minecraft, view, focus);
            cachedKey = key;
        }
        var pose = context.poseStack();
        pose.pushPose();
        pose.translate(-camera.pos.x(), -camera.pos.y(), -camera.pos.z());
        var geometry = new ArrayList<>(cachedGeometry);
        net.methanium.veiled.client.editor.navigation.PathEditorRenderer.addGeometry(minecraft, camera, geometry);
        for(var marker:net.methanium.veiled.client.panorama.RoomBorderMarkers.visible(camera.pos))
            cuboid(geometry,marker.getX(),marker.getY(),marker.getZ(),marker.getX()+1,marker.getY()+1,marker.getZ()+1,0xFF36BFD0);
        var book = ClientMapEditorState.cartography();
        var page = book == null ? null : book.page(ClientMapEditorState.cartographyPage());
        if (page != null) for (var region : page.worldRegions()) {
            var vertices = region.outline();
            for (int i = 0; i < vertices.size(); i++) {
                var a = vertices.get(i); var b = vertices.get((i + 1) % vertices.size());
                var bottom = new Vec3(a.x(), region.minY(), a.y()); var top = new Vec3(a.x(), region.maxY(), a.y());
                geometry.add(new Line(bottom, new Vec3(b.x(), region.minY(), b.y()), 0xB036BFD0, 2));
                geometry.add(new Line(top, new Vec3(b.x(), region.maxY(), b.y()), 0xB036BFD0, 2));
                geometry.add(new Line(bottom, top, 0xB036BFD0, 2));
            }
        }
        var first = ClientMapEditorState.capturedRegionCorner();
        if (first != null) {
            var second = minecraft.player.blockPosition();
            cuboid(geometry, Math.min(first.getX(), second.getX()), Math.min(first.getY(), second.getY()), Math.min(first.getZ(), second.getZ()),
                Math.max(first.getX(), second.getX()) + 1, Math.max(first.getY(), second.getY()) + 1, Math.max(first.getZ(), second.getZ()) + 1, 0xFFE46820);
        }
        context.submitNodeCollector().submitCustomGeometry(pose, RenderTypes.linesTranslucent(),
            (transform, vertices) -> geometry.forEach(line -> draw(transform, vertices, line)));
        pose.popPose();
    }

    private static List<Line> buildGeometry(Minecraft minecraft, net.methanium.veiled.network.view.cartography.MapEditorView view,
            MapEditorMarkers.Marker focus) {
        List<Line> lines = new ArrayList<>();
        var issue = ClientMapEditorState.issueLocation();
        if (issue != null) {
            ring(lines, issue.x() + .5, issue.y() + .05, issue.z() + .5, .8, 0xFFFF5555, 4, false);
            var bottom = new Vec3(issue.x() + .5, issue.y(), issue.z() + .5);
            lines.add(new Line(bottom, bottom.add(0, 4, 0), 0xFFFF5555, 4));
        }
        for (var marker : MapEditorMarkers.markers(view)) {
            if (!ClientMapEditorState.overlay(marker.overlay())) continue;
            var region = marker.region();
            var kind = ClientMapEditorState.overlay("issues") ? MapEditorIssueStyles.kind(view, marker.target(), marker.kind()) : marker.kind();
            int color = 0xD0000000 | EditorMarkerStyle.textColor(kind);
            float width = marker.equals(focus) || marker.target().equals(ClientMapEditorState.selectedTarget()) ? 4 : 2;
            ring(lines, region.x(), region.y() + 0.08, region.z(), region.radius(), color, width,
                kind == EditorMarkerKind.WARNING || kind == EditorMarkerKind.INVALID);
            if (marker.kind() != EditorMarkerKind.MEETING) {
                double yaw = Math.toRadians(region.yaw());
                double pitch = Math.toRadians(region.pitch());
                Vec3 start = new Vec3(region.x(), region.y() + 0.15, region.z());
                Vec3 direction = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
                arrow(lines, start, start.add(direction.scale(Math.min(region.radius(), 2))), color, width);
            }
        }
        if (ClientMapEditorState.overlay("day")) for (var location : view.spatial().locations()) {
            var target = location.target();
            ring(lines, target.x(), target.y() + .08, target.z(), target.radius(), 0xD036BFD0, 2, false);
            double yaw = Math.toRadians(target.yaw()), pitch = Math.toRadians(target.pitch());
            var start = new Vec3(target.x(), target.y() + .15, target.z());
            var direction = new Vec3(-Math.sin(yaw) * Math.cos(pitch), -Math.sin(pitch), Math.cos(yaw) * Math.cos(pitch));
            arrow(lines, start, start.add(direction.scale(Math.min(target.radius(), 2))), 0xD036BFD0, 2);
        }
        if (ClientMapEditorState.overlay("play-area")) for (var volume : view.spatial().triggerVolumes())
            cuboid(lines, volume.minX(), volume.minY(), volume.minZ(), volume.maxX(), volume.maxY(), volume.maxZ(), 0xB0E46820);
        if (ClientMapEditorState.overlay("play-area") && view.playArea() != null) {
            addPlayAreaContour(lines, view.playArea().shape(), minecraft.player.getY() + .08);
        }
        for (int i = 0; i < view.slots().size(); i++) {
            var slot = view.slots().get(i);
            if (ClientMapEditorState.overlay("pairing") && slot.house() != null && slot.seat() != null) {
                lines.add(new Line(center(slot.house()), center(slot.seat()), 0x8055FFAA, 1));
            }
            var next = view.slots().get((i + 1) % view.slots().size());
            if (ClientMapEditorState.overlay("order") && view.slots().size() > 1 && slot.seat() != null && next.seat() != null) {
                arrow(lines, center(slot.seat()), center(next.seat()), 0xB055FFFF, 1);
            }
        }
        return List.copyOf(lines);
    }

    private static void addPlayAreaContour(List<Line> lines, net.methanium.veiled.map.model.geometry.PlayArea area, double y) {
        net.methanium.veiled.position.boundary.CompiledBoundaryVolume volume;
        try {
            volume = boundaries.compile(new net.methanium.veiled.position.boundary.BoundaryVolume("editor",
                net.methanium.veiled.position.boundary.BoundaryReason.MAP, area,
                new net.methanium.veiled.position.boundary.VerticalPolicy.Unbounded()));
        } catch (IllegalArgumentException rejected) {
            return;
        }
        var contour = volume.contour();
        for (int i = 0; i < contour.size(); i++) {
            var a = contour.get(i).add(volume.origin());
            var b = contour.get((i + 1) % contour.size()).add(volume.origin());
            lines.add(new Line(new Vec3(a.x(), y, a.z()), new Vec3(b.x(), y, b.z()), 0xB0FFFFFF, 2));
        }
    }

    private static Vec3 center(net.methanium.veiled.network.view.cartography.MapEditorRegionView region) {
        return new Vec3(region.x(), region.y() + 0.15, region.z());
    }

    private static void cuboid(List<Line> lines, double minX, double minY, double minZ, double maxX, double maxY, double maxZ, int color) {
        var corners = new Vec3[] {new Vec3(minX, minY, minZ), new Vec3(maxX, minY, minZ), new Vec3(maxX, minY, maxZ), new Vec3(minX, minY, maxZ),
            new Vec3(minX, maxY, minZ), new Vec3(maxX, maxY, minZ), new Vec3(maxX, maxY, maxZ), new Vec3(minX, maxY, maxZ)};
        for (int i = 0; i < 4; i++) {
            lines.add(new Line(corners[i], corners[(i + 1) % 4], color, 2));
            lines.add(new Line(corners[i + 4], corners[(i + 1) % 4 + 4], color, 2));
            lines.add(new Line(corners[i], corners[i + 4], color, 2));
        }
    }

    private static void ring(List<Line> lines, double x, double y, double z, double radius, int color, float width, boolean dashed) {
        int segments = Math.clamp((int) Math.ceil(radius * 12), 48, 512);
        for (int i = 0; i < segments; i++) {
            if (dashed && i % 4 >= 2) continue;
            double a = 2 * Math.PI * i / segments;
            double b = 2 * Math.PI * (i + 1) / segments;
            lines.add(new Line(new Vec3(x + Math.cos(a) * radius, y, z + Math.sin(a) * radius),
                new Vec3(x + Math.cos(b) * radius, y, z + Math.sin(b) * radius), color, width));
        }
    }

    private static void arrow(List<Line> lines, Vec3 a, Vec3 b, int color, float width) {
        Vec3 direction = b.subtract(a);
        if (direction.lengthSqr() < 0.0001) return;
        lines.add(new Line(a, b, color, width));
        Vec3 back = direction.normalize().scale(-Math.min(0.5, direction.length() / 3));
        Vec3 side = new Vec3(-direction.z, 0, direction.x).normalize().scale(back.length() / 2);
        lines.add(new Line(b, b.add(back).add(side), color, width));
        lines.add(new Line(b, b.add(back).subtract(side), color, width));
    }

    private static void draw(PoseStack.Pose pose, VertexConsumer vertices, Line line) {
        Vec3 normal = line.b().subtract(line.a()).normalize();
        for (Vec3 point : List.of(line.a(), line.b())) {
            vertices.addVertex(pose, (float) point.x, (float) point.y, (float) point.z).setColor(line.color())
                .setNormal(pose, (float) normal.x, (float) normal.y, (float) normal.z).setLineWidth(line.width());
        }
    }
}
