package net.methanium.veiled.client.editor.navigation;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.editor.MapEditorGeometryRenderer.Line;
import net.methanium.veiled.map.navigation.PathPointPlacement;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.Vec3;

public final class PathEditorRenderer {
    private static final int COMPILED = 0xFF67DBBE;
    private static final int SOURCE = 0xFFABC0CC;
    private static final int HOVERED = 0xFFFFBB66;
    private static final int SELECTED = 0xFFFAE99F;
    private static final int INVALID = 0xFFFF6868;

    private PathEditorRenderer() {}

    public static void addGeometry(Minecraft client, CameraRenderState camera, List<Line> lines) {
        var overlay = PathEditorTool.overlay(client, camera);
        if (overlay == null) return;
        var geometry = overlay.geometry();
        var hoveredPoint = overlay.hit() instanceof PathEditorHit.Point point ? point.id() : null;
        var hoveredLinks = switch (overlay.hit()) {
            case PathEditorHit.Point point -> geometry.incident(point.id());
            case PathEditorHit.Link link -> Set.of(link.id());
            default -> Set.of();
        };
        var range = new AABB(camera.pos, camera.pos).inflate(2 * PathPointPlacement.RANGE);
        java.util.function.Predicate<AABB> visible = bounds -> range.intersects(bounds)
            && (camera.cullFrustum == null || camera.cullFrustum.isVisible(bounds));
        java.util.function.Consumer<PathEditorGeometry.Entry> draw = entry -> {
            var segment = entry.segment();
            if (segment == null) {
                boolean hovered = entry.id().equals(hoveredPoint);
                handle(lines, entry.from(), hovered ? HOVERED : COMPILED, hovered ? 5 : 2);
            } else {
                boolean selected = entry.id().equals(overlay.splitLink());
                boolean hovered = hoveredLinks.contains(entry.id());
                int color = segment.compiled() ? COMPILED : SOURCE;
                if (selected) color = SELECTED;
                else if (hovered) color = HOVERED;
                segment(lines, segment, color, selected || hovered ? 4 : 2);
            }
        };
        geometry.visible(visible, entry -> {
            if (overlay.compiled() == null || entry.segment() == null) draw.accept(entry);
        });
        if (overlay.compiled() != null) overlay.compiled().visible(visible, draw);
        if (overlay.source() != null) {
            Vec3 source = geometry.points().get(overlay.source());
            handle(lines, source, SELECTED, 4);
            lines.add(new Line(source, overlay.previewEnd(), SELECTED, 2));
        }
        if (overlay.hit() instanceof PathEditorHit.Terrain terrain) {
            handle(lines, PathEditorGeometry.onSurface(terrain.feet()), terrain.supported() ? SELECTED : INVALID, 3);
        }
    }

    private static void handle(List<Line> lines, Vec3 at, int color, float width) {
        lines.add(new Line(at.add(-.12, 0, 0), at.add(.12, 0, 0), color, width));
        lines.add(new Line(at.add(0, -.10, 0), at.add(0, .10, 0), color, width));
        lines.add(new Line(at.add(0, 0, -.12), at.add(0, 0, .12), color, width));
    }

    private static void segment(List<Line> lines, PathEditorGeometry.Segment segment, int color, float width) {
        lines.add(new Line(segment.from(), segment.to(), color, width));
        if (segment.arrow()) {
            var tip = segment.from().lerp(segment.to(), .65);
            var direction = segment.to().subtract(segment.from()).normalize();
            var back = tip.subtract(direction.scale(.25));
            var side = new Vec3(-direction.z, 0, direction.x).normalize().scale(.12);
            lines.add(new Line(tip, back.add(side), color, width));
            lines.add(new Line(tip, back.subtract(side), color, width));
        }
    }
}
