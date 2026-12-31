package net.methanium.veiled.client.editor.navigation;

import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.editor.MapEditorGeometryRenderer;
import net.methanium.veiled.client.editor.MapEditorGeometryRenderer.Line;
import net.methanium.veiled.network.payload.cartography.AuthoredPathWindowProtocol.Query;
import net.minecraft.client.Minecraft;
import net.minecraft.client.renderer.state.level.CameraRenderState;
import net.minecraft.world.phys.Vec3;

public final class PathEditorRenderer {
    private static final int COMPILED = 0xFF67DBBE;
    private static final int DESTINATION = 0xFF88ADF8;
    private static final int EXPLICIT_DESTINATION = 0xFF74C3A0;
    private static final int SOURCE = 0xFFABC0CC;
    private static final int HOVERED = 0xFFFFBB66;
    private static final int SELECTED = 0xFFFAE99F;
    private static final int INVALID = 0xFFFF6868;
    private static final int CORRIDOR_SECTION = 0xCDB899FF;
    private static final int ENTRY_REGION = 0xE5FFC060;
    private static final int AUTHORED_BOX_LIMIT = 96;
    private static final double RAIL_SPACING = .12;

    private PathEditorRenderer() {}

    public static void addGeometry(Minecraft client, CameraRenderState camera, List<Line> lines) {
        var overlay = PathEditorTool.overlay(client, camera);
        if (overlay == null) return;
        if (PathEditorTool.active(client)) {
            int drawn = 0;
            for (var bound : ClientPathSource.authoredBounds(client.player.position())) {
                var box = bound.box();
                if (!overlay.visible().test(box)) continue;
                int color = bound.query() == Query.SECTIONS ? CORRIDOR_SECTION : ENTRY_REGION;
                MapEditorGeometryRenderer.cuboid(lines, box.minX, box.minY, box.minZ, box.maxX, box.maxY, box.maxZ, color);
                if (++drawn == AUTHORED_BOX_LIMIT) break;
            }
        }

        var geometry = overlay.geometry();
        var hoveredLinks = switch (overlay.hit()) {
            case PathEditorHit.Point point -> geometry.incident(point.id());
            case PathEditorHit.Link link -> Set.of(link.id());
            case null -> Set.of();
            default -> Set.of();
        };
        java.util.function.Consumer<PathEditorGeometry.Entry> draw = entry -> {
            var segment = entry.segment();
            if (segment == null) {
                boolean hovered = entry.hit().equals(overlay.hit());
                if (entry.hit() instanceof PathEditorHit.Destination destination) {
                    int color = switch (PathEditorTool.destinationStatus(destination.id())) {
                        case BROKEN -> INVALID;
                        case EXPLICIT -> EXPLICIT_DESTINATION;
                        case AUTOMATIC -> DESTINATION;
                        case UNKNOWN -> SOURCE;
                    };
                    destination(lines, entry.from(), color, hovered ? 4 : 2);
                } else {
                    handle(lines, entry.from(), hovered ? HOVERED : COMPILED, hovered ? 5 : 2);
                }
            } else {
                boolean road = entry.hit() instanceof PathEditorHit.Link;
                boolean selected = road && entry.id().equals(overlay.splitLink());
                boolean hovered = entry.hit().equals(overlay.hit()) || road && hoveredLinks.contains(entry.id())
                    || entry.hit() instanceof PathEditorHit.Approach approach && (
                        overlay.hit() instanceof PathEditorHit.Approach focused
                            && approach.destinationId().equals(focused.destinationId()) && approach.pointId().equals(focused.pointId())
                        || overlay.hit() instanceof PathEditorHit.Point point && approach.pointId().equals(point.id())
                        || overlay.hit() instanceof PathEditorHit.Destination destination && approach.destinationId().equals(destination.id()));
                int color = segment.compiled() ? COMPILED : road ? SOURCE : DESTINATION;
                if (selected) color = SELECTED;
                else if (hovered) color = HOVERED;
                var link = road ? geometry.links().get(entry.id()) : null;
                segment(lines, segment, color, selected || hovered ? 4 : 2, link == null ? 1 : link.preference().ordinal() + 1);
            }
        };
        geometry.visible(overlay.visible(), draw);
        if (overlay.compiled() != null) overlay.compiled().visible(overlay.visible(), draw);
        if (overlay.source() != null) {
            Vec3 source = overlay.source();
            handle(lines, source, SELECTED, 4);
            lines.add(new Line(source, overlay.previewEnd(), SELECTED, 2));
        }
        if (overlay.hit() instanceof PathEditorHit.Terrain terrain) {
            handle(lines, PathEditorGeometry.onSurface(terrain.feet()), terrain.supported() ? SELECTED : INVALID, 3);
        }
    }

    private static void destination(List<Line> lines, Vec3 at, int color, float width) {
        var north = at.add(0, 0, -.20);
        var east = at.add(.20, 0, 0);
        var south = at.add(0, 0, .20);
        var west = at.add(-.20, 0, 0);
        lines.add(new Line(north, east, color, width));
        lines.add(new Line(east, south, color, width));
        lines.add(new Line(south, west, color, width));
        lines.add(new Line(west, north, color, width));
    }

    private static void handle(List<Line> lines, Vec3 at, int color, float width) {
        lines.add(new Line(at.add(-.12, 0, 0), at.add(.12, 0, 0), color, width));
        lines.add(new Line(at.add(0, -.10, 0), at.add(0, .10, 0), color, width));
        lines.add(new Line(at.add(0, 0, -.12), at.add(0, 0, .12), color, width));
    }

    private static void segment(List<Line> lines, PathEditorGeometry.Segment segment, int color, float width, int rails) {
        if (!segment.from().equals(segment.to())) {
            var along = segment.to().subtract(segment.from());
            var side = along.horizontalDistanceSqr() < 1e-6 ? new Vec3(1, 0, 0) : new Vec3(-along.z, 0, along.x).normalize();
            // Stronger links show as two or three parallel lines.
            for (int rail = 0; rail < rails; rail++) {
                var offset = side.scale((rail - (rails - 1) / 2.0) * RAIL_SPACING);
                lines.add(new Line(segment.from().add(offset), segment.to().add(offset), color, width));
            }
        }
        if (segment.terminalEnd()) destination(lines, segment.to(), color, width);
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
