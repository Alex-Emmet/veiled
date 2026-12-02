package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;

import java.util.List;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.map.authoring.target.EditorTarget;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.network.chat.Component;

final class MapOverviewRenderer {
    private MapOverviewRenderer() {}

    static void render(GuiGraphicsExtractor graphics, MapEditorView view, List<MapEditorScreen.Choice> choices,
            MapOverviewProjection projection, int mouseX, int mouseY) {
        var bounds = projection.bounds();
        var font = Minecraft.getInstance().font;
        graphics.fill(bounds.left(), bounds.top(), bounds.right(), bounds.bottom(), 0xE0141820);
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        var area = view.playArea();
        if (area != null) {
            if (!(area.shape() instanceof net.methanium.veiled.map.model.geometry.CircularPlayArea)) {
                var world = area.shape().bounds();
                var vertices = area.shape() instanceof net.methanium.veiled.map.model.geometry.PolygonArea polygon ? polygon.vertices() : List.of(
                    new net.methanium.veiled.map.cartography.model.MapPoint(world.minX(), world.minZ()), new net.methanium.veiled.map.cartography.model.MapPoint(world.maxX(), world.minZ()),
                    new net.methanium.veiled.map.cartography.model.MapPoint(world.maxX(), world.maxZ()), new net.methanium.veiled.map.cartography.model.MapPoint(world.minX(), world.maxZ()));
                for (int i = 0; i < vertices.size(); i++) {
                    var a = projection.project(vertices.get(i).x(), vertices.get(i).y());
                    var b = projection.project(vertices.get((i + 1) % vertices.size()).x(), vertices.get((i + 1) % vertices.size()).y());
                    MapCanvasRenderer.line(graphics, new net.methanium.veiled.map.cartography.model.MapPoint(a.centerX(), a.centerY()),
                        new net.methanium.veiled.map.cartography.model.MapPoint(b.centerX(), b.centerY()), 0xFFBFC3CA);
                }
            } else {
                int samples = Math.max(64, Math.min(1024, (int) (area.radius() * projection.scale() * 7)));
                for (int i = 0; i < samples; i++) {
                    double angle = i * Math.PI * 2 / samples;
                    var point = projection.project(area.centerX() + Math.cos(angle) * area.radius(), area.centerZ() + Math.sin(angle) * area.radius());
                    int x = (int) Math.round(point.centerX()), y = (int) Math.round(point.centerY());
                    graphics.fill(x, y, x + 1, y + 1, 0xFFBFC3CA);
                }
            }
            var center = projection.project(area.centerX(), area.centerZ());
            graphics.outline((int) center.centerX() - 2, (int) center.centerY() - 2, 5, 5, 0xFFFFFFFF);
        }
        for (var choice : choices) {
            if (choice.region() == null) continue;
            var point = projection.project(choice.region().x(), choice.region().z());
            int x = (int) Math.round(point.centerX()), y = (int) Math.round(point.centerY());
            int color = switch (choice.target().kind()) {
                case HOUSE -> 0xFF88CC88;
                case SEAT -> 0xFF88BBFF;
                case EXECUTION -> 0xFFFF8888;
                case DAY_SPAWN -> 0xFFFFFF88;
                case MEETING_AREA -> 0xFFCC88FF;
            };
            graphics.fill(x - 3, y - 3, x + 4, y + 4, color);
            if (choice.target().equals(ClientMapEditorState.selectedTarget())) graphics.outline(x - 6, y - 6, 13, 13, 0xFFFFFFFF);
            String key = "screen.veiled.map_editor.marker_short." + choice.target().kind().name().toLowerCase(java.util.Locale.ROOT);
            graphics.text(font, Component.translatable(key, choice.target().index() + 1), x + 6, y - 4, color, true);
        }
        graphics.disableScissor();
        var hovered = targetAt(choices, projection, mouseX, mouseY);
        if (hovered != null) choices.stream().filter(choice -> choice.target().equals(hovered)).findFirst()
            .ifPresent(choice -> graphics.setTooltipForNextFrame(font, choice.label(), mouseX, mouseY));
    }

    static EditorTarget targetAt(List<MapEditorScreen.Choice> choices, MapOverviewProjection projection, double x, double y) {
        if (!projection.bounds().contains(x, y)) return null;
        EditorTarget target = null;
        double best = 100;
        for (var choice : choices) {
            if (choice.region() == null) continue;
            var point = projection.project(choice.region().x(), choice.region().z());
            double distance = Math.pow(point.centerX() - x, 2) + Math.pow(point.centerY() - y, 2);
            if (distance < best) { best = distance; target = choice.target(); }
        }
        return target;
    }
}
