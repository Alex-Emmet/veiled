package net.methanium.veiled.client.editor.navigation;

import java.util.ArrayList;
import java.util.List;
import net.methanium.veiled.client.editor.MapEditorGeometryRenderer.Line;
import net.methanium.veiled.map.navigation.PathLink;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

public final class PathEditorRenderer {
    private static final int COMMITTED = 0xFF67DBBE;
    private static final int HOVERED = 0xFFFFBB66;
    private static final int SELECTED = 0xFFFAE99F;
    private static final int INVALID = 0xFFFF6868;
    private static PathEditorGeometry cached;
    private static List<Line> committed = List.of();

    private PathEditorRenderer() {}

    static void clear() {
        cached = null;
        committed = List.of();
    }

    public static void addGeometry(Minecraft client, CameraRenderState camera, List<Line> lines) {
        var overlay = PathEditorTool.overlay(client, camera);
        if (overlay == null) return;
        var geometry = overlay.geometry();
        if (cached != geometry) {
            var next = new ArrayList<Line>();
            geometry.points().values().forEach(point -> handle(next, point, COMMITTED, 2));
            geometry.links().values().forEach(segment -> segment(next, segment, COMMITTED, 2));
            cached = geometry;
            committed = List.copyOf(next);
        }
        lines.addAll(committed);
        if (overlay.source() != null) {
            Vec3 source = geometry.points().get(overlay.source());
            handle(lines, source, SELECTED, 4);
            lines.add(new Line(source, overlay.previewEnd(), SELECTED, 2));
        }
        switch (overlay.hit()) {
            case PathEditorHit.Point point -> {
                handle(lines, geometry.points().get(point.id()), HOVERED, 5);
                for (var segment : geometry.incident(point.id())) segment(lines, segment, HOVERED, 4);
            }
            case PathEditorHit.Link link -> segment(lines, geometry.links().get(link.id()), HOVERED, 4);
            case PathEditorHit.Terrain terrain ->
                handle(lines, PathEditorGeometry.onSurface(terrain.feet()), terrain.supported() ? SELECTED : INVALID, 3);
            case PathEditorHit.Miss ignored -> {}
        }
    }

    private static void handle(List<Line> lines, Vec3 at, int color, float width) {
        lines.add(new Line(at.add(-.12, 0, 0), at.add(.12, 0, 0), color, width));
        lines.add(new Line(at.add(0, -.10, 0), at.add(0, .10, 0), color, width));
        lines.add(new Line(at.add(0, 0, -.12), at.add(0, 0, .12), color, width));
    }

    private static void segment(List<Line> lines, PathEditorGeometry.Segment segment, int color, float width) {
        lines.add(new Line(segment.from(), segment.to(), color, width));
        if (segment.direction() == PathLink.Direction.FORWARD) {
            var tip = segment.from().lerp(segment.to(), .65);
            var direction = segment.to().subtract(segment.from()).normalize();
            var back = tip.subtract(direction.scale(.25));
            var side = new Vec3(-direction.z, 0, direction.x).normalize().scale(.12);
            lines.add(new Line(tip, back.add(side), color, width));
            lines.add(new Line(tip, back.subtract(side), color, width));
        }
    }
}
