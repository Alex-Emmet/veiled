package net.methanium.veiled.client.screen.cartography.editor;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.client.editor.*;
import net.methanium.veiled.client.screen.book.reference.RoleBookTextRenderer;

import net.methanium.veiled.client.editor.navigation.PathEditorTool;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.navigation.PathLink;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.AbstractWidget;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.network.chat.Component;

final class MapEditorGeometryPanel {
    interface Port {
        <T extends AbstractWidget> T add(T widget);
        void label(Component text, int x, int y);
        void applyField(String key, MapEditorAction action);
        void send(MapEditorAction action);
        void close();
    }

    private final Font font;
    private final MapEditorFields fields;
    private final Port port;
    private final Minecraft minecraft = Minecraft.getInstance();
    private EditBox radius, verticalTolerance, playAreaRadius, minimumY, maximumY;
    private Button applyVertical;
    private Component radiusError, toleranceError, playAreaError;

    MapEditorGeometryPanel(Font font, MapEditorFields fields, Port port) {
        this.font = font; this.fields = fields; this.port = port;
    }

    void resetWidgets() { radius = verticalTolerance = playAreaRadius = minimumY = maximumY = null; applyVertical = null; }

    void tick(boolean saving) {
        if (applyVertical != null) applyVertical.active = validVerticalBounds() && !saving
            && !fields.conflicted("minY") && !fields.conflicted("maxY");
    }

    void renderErrors(GuiGraphicsExtractor graphics, int x) {
        drawError(graphics, radiusError, x, radius == null ? 0 : radius.getY() + 52, 145);
        drawError(graphics, toleranceError, x + 155, verticalTolerance == null ? 0 : verticalTolerance.getY() + 52, 145);
        drawError(graphics, playAreaError, x, playAreaRadius == null ? 0 : playAreaRadius.getY() + 24, 300);
        if (minimumY != null && !validVerticalBounds()) drawError(graphics,
            Component.translatable("screen.veiled.map_editor.vertical_bounds_invalid",
                minecraft.level == null ? "?" : minecraft.level.getMinY(),
                minecraft.level == null ? "?" : minecraft.level.getMaxY()), x, minimumY.getY() + 52, 300);
    }

    private void drawError(GuiGraphicsExtractor graphics, Component error, int x, int y, int maximumWidth) {
        if (error != null) RoleBookTextRenderer.drawWrapped(graphics, font,
            error.copy().withStyle(net.minecraft.ChatFormatting.RED), x, y, maximumWidth);
    }

    int buildAcoustic(int x, int y) {
        Button inspectAcoustic = port.add(Button.builder(Component.translatable("screen.veiled.map_editor.inspect_acoustic"), button ->
            port.send(new MapEditorAction.InspectAcoustic())).bounds(x, y, 300, 20).build());
        inspectAcoustic.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.inspect_acoustic")));
        y += 26;
        return y;
    }

    int buildLocationFields(MapEditorScreen.Choice selected, int x, int y) {
        Component position = selected.region() == null ? Component.translatable("screen.veiled.map_editor.missing")
            : Component.literal("%.1f, %.1f, %.1f".formatted(selected.region().x(), selected.region().y(), selected.region().z()));
        port.label(selected.label().copy().append(": ").append(position), x, y);
        y += font.split(selected.label().copy().append(": ").append(position), 300).size() * font.lineHeight + 6;
        port.label(Component.translatable("screen.veiled.map_editor.radius"), x, y);
        port.label(Component.translatable("screen.veiled.map_editor.vertical_tolerance"), x + 155, y);
        y += 12;
        radius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.radius"));
        fields.bind("radius:" + selected.target(), radius, Double.toString(selected.region() == null ? 1.5 : selected.region().radius()));
        port.add(radius);
        verticalTolerance = new EditBox(font, x + 155, y, 145, 20,
            Component.translatable("screen.veiled.map_editor.vertical_tolerance"));
        fields.bind("tolerance:" + selected.target(), verticalTolerance, Double.toString(selected.region() == null
            ? net.methanium.veiled.map.model.position.PositionRegion.DEFAULT_VERTICAL_TOLERANCE : selected.region().verticalTolerance()));
        port.add(verticalTolerance);
        y += 26;
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.apply_radius"), button -> {
            Double value = parse(radius.getValue());
            radiusError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.radius_invalid") : null;
            if (radiusError == null) port.applyField("radius:" + selected.target(), new MapEditorAction.Resize(selected.target(), value));
        }).bounds(x, y, 145, 20).build());
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_tolerance"), button -> {
            Double value = parse(verticalTolerance.getValue());
            toleranceError = value == null || value <= 0 ? Component.translatable("screen.veiled.map_editor.vertical_tolerance_invalid") : null;
            if (toleranceError == null) port.applyField("tolerance:" + selected.target(), new MapEditorAction.SetVerticalTolerance(selected.target(), value));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26 + Math.max(errorHeight("screen.veiled.map_editor.radius_invalid", 145),
            errorHeight("screen.veiled.map_editor.vertical_tolerance_invalid", 145));
        return y;
    }

    int buildPlayAreaTab(MapEditorView view, int x, int y) {
        if (view.playArea() != null) {
            var area = view.playArea();
            var summary = Component.translatable("screen.veiled.map_editor.area_summary", area.centerX(), area.centerZ(), area.radius());
            port.label(summary, x, y);
            y += font.split(summary, 300).size() * font.lineHeight + 6;
        }
        if (view.playArea() != null) {
            var contract = view.playArea().contract();
            var summary = Component.translatable("screen.veiled.map_editor.boundary_clearance",
                view.playArea().shape() instanceof net.methanium.veiled.map.model.geometry.CircularPlayArea
                    && contract.equals(net.methanium.veiled.position.boundary.BoundaryGeometryContract.V1)
                    ? contract.maxCircleInwardError() : 0, .6);
            port.label(summary, x, y);
            y += font.split(summary, 300).size() * font.lineHeight + 6;
        }
        if (view.verticalBounds() != null) {
            var summary = Component.translatable("hud.veiled.map_editor.vertical_bounds", view.verticalBounds().minY(), view.verticalBounds().maxY());
            port.label(summary, x, y);
            y += font.split(summary, 300).size() * font.lineHeight + 6;
        }
        port.label(Component.translatable("screen.veiled.map_editor.play_area_radius"), x, y);
        y += 12;
        playAreaRadius = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.play_area_radius"));
        fields.bind("area", playAreaRadius, Double.toString(view.playArea() == null ? 16 : view.playArea().radius()));
        boolean circular = view.playArea() == null || view.playArea().shape() instanceof net.methanium.veiled.map.model.geometry.CircularPlayArea;
        playAreaRadius.setEditable(circular);
        port.add(playAreaRadius);
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_radius"), button -> {
            Double value = parse(playAreaRadius.getValue());
            playAreaError = value == null || value < 0.1 ? Component.translatable("screen.veiled.map_editor.play_area_radius_invalid") : null;
            if (playAreaError == null) port.applyField("area", new MapEditorAction.SetPlayAreaRadius(value));
        }).bounds(x + 155, y, 145, 20).build()).active = circular;
        y += 26 + errorHeight("screen.veiled.map_editor.play_area_radius_invalid", 300);
        port.label(Component.translatable("screen.veiled.map_editor.minimum_y"), x, y);
        port.label(Component.translatable("screen.veiled.map_editor.maximum_y"), x + 155, y);
        y += 12;
        minimumY = new EditBox(font, x, y, 145, 20, Component.translatable("screen.veiled.map_editor.minimum_y"));
        maximumY = new EditBox(font, x + 155, y, 145, 20, Component.translatable("screen.veiled.map_editor.maximum_y"));
        fields.bind("minY", minimumY, Integer.toString(view.verticalBounds() == null ? -10 : view.verticalBounds().minY()));
        fields.bind("maxY", maximumY, Integer.toString(view.verticalBounds() == null ? 10 : view.verticalBounds().maxY()));
        port.add(minimumY);
        port.add(maximumY);
        y += 26;
        applyVertical = port.add(Button.builder(Component.translatable("screen.veiled.map_editor.apply_vertical_bounds"), button -> {
            if (validVerticalBounds() && !fields.conflicted("minY") && !fields.conflicted("maxY")) port.send(new MapEditorAction.SetVerticalBounds(
                Integer.parseInt(minimumY.getValue()), Integer.parseInt(maximumY.getValue())));
        }).bounds(x, y, 300, 20).build());
        applyVertical.active = validVerticalBounds();
        y += 26 + errorHeight("screen.veiled.map_editor.vertical_bounds_invalid", 300);
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.set_play_area_center"), button ->
            port.send(new MapEditorAction.SetPlayAreaCenter())).bounds(x, y, 145, 20).build());
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.fit_vertical_bounds"), button ->
            port.send(new MapEditorAction.FitVerticalBounds())).bounds(x + 155, y, 145, 20).build());
        y += 26;
        return y;
    }

    int buildLocationActions(MapEditorScreen.Choice selected, int x, int y) {
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.place"), button ->
            port.send(new MapEditorAction.Place(selected.target()))).bounds(x, y, 145, 20).build());
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.clear"), button ->
            port.send(new MapEditorAction.Clear(selected.target()))).bounds(x + 155, y, 145, 20).build());
        y += 26;
        var teleport = port.add(Button.builder(Component.translatable("screen.veiled.map_editor.teleport"), button -> {
            port.send(new MapEditorAction.Goto(selected.target()));
            port.close();
        }).bounds(x, y, 145, 20).build());
        teleport.active = selected.region() != null;
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.rotate"), button -> {
            if (minecraft.player != null) port.send(new MapEditorAction.Rotate(selected.target(),
                minecraft.player.getYRot(), minecraft.player.getXRot()));
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.move_path_point"), button -> {
            port.close();
            PathEditorTool.startEdit(PathEditorTool.Mode.MOVE);
        }).bounds(x, y, 145, 20).build());
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.split_path_link"), button -> {
            port.close();
            PathEditorTool.startEdit(PathEditorTool.Mode.SPLIT);
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.one_way_path_link"), button -> {
            port.close();
            PathEditorTool.startLink(PathLink.Direction.FORWARD);
        }).bounds(x, y, 145, 20).build());
        port.add(Button.builder(Component.translatable("screen.veiled.map_editor.two_way_path_link"), button -> {
            port.close();
            PathEditorTool.startLink(PathLink.Direction.BOTH);
        }).bounds(x + 155, y, 145, 20).build());
        y += 26;
        var preference = port.add(Button.builder(Component.translatable("screen.veiled.map_editor.path_link_preference"), button -> {
            port.close();
            PathEditorTool.startEdit(PathEditorTool.Mode.PREFERENCE);
        }).bounds(x, y, 300, 20).build());
        preference.setTooltip(net.minecraft.client.gui.components.Tooltip.create(
            Component.translatable("tooltip.veiled.map_editor.path_link_preference")));
        return y + 26;
    }

    private int errorHeight(String key, int maximumWidth) {
        return font.split(Component.translatable(key), maximumWidth).size() * font.lineHeight + 8;
    }

    private static Double parse(String value) {
        try {
            double parsed = Double.parseDouble(value);
            return Double.isFinite(parsed) ? parsed : null;
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    private boolean validVerticalBounds() {
        try {
            int min = Integer.parseInt(minimumY.getValue());
            int max = Integer.parseInt(maximumY.getValue());
            return min <= max && (minecraft.level == null || min >= minecraft.level.getMinY() && max <= minecraft.level.getMaxY());
        } catch (NumberFormatException invalid) {
            return false;
        }
    }

}
