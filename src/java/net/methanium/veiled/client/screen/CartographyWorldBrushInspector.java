package net.methanium.veiled.client.screen;

import net.methanium.veiled.map.MapEditorAction;
import net.methanium.veiled.map.cartography.CartographyPaintSource;
import net.minecraft.network.chat.Component;

final class CartographyWorldBrushInspector {
    private final WorldBrushInspectorContext ui;
    private boolean outline;
    private boolean restrictY;

    CartographyWorldBrushInspector(WorldBrushInspectorContext ui) { this.ui = ui; }

    void build() {
        CartographyPaintSettings paint = ui.paintSettings();
        ui.actionLiteral("Paint source: " + paint.source().name(), () -> {
            paint.setSource(switch (paint.source()) {
                case MANUAL -> CartographyPaintSource.SURFACE;
                case SURFACE -> CartographyPaintSource.BELOW_PLAYER;
                case BELOW_PLAYER -> CartographyPaintSource.MANUAL;
            });
            ui.rebuild();
        });
        if (paint.source() == CartographyPaintSource.MANUAL) {
            ui.actionLiteral("Primary #%06X".formatted(paint.primary() & 0xFFFFFF),
                () -> ui.openBrushColor(CartographyPaintSettings.Slot.PRIMARY));
            ui.actionLiteral("Secondary #%06X".formatted(paint.secondary() & 0xFFFFFF),
                () -> ui.openBrushColor(CartographyPaintSettings.Slot.SECONDARY));
            ui.action("screen.veiled.cartography.swap_colors", () -> { paint.swap(); ui.rebuild(); });
        } else {
            ui.caption(Component.translatable(paint.source() == CartographyPaintSource.SURFACE
                ? "screen.veiled.cartography.paint_surface_hint"
                : "screen.veiled.cartography.paint_below_hint").getString());
        }

        if (ui.worldBrushActive()) {
            ui.caption(Component.translatable("screen.veiled.cartography.brush_auto_accept").getString());
            return;
        }
        ui.action(outline ? "screen.veiled.cartography.brush_outline" : "screen.veiled.cartography.brush_freehand",
            () -> { outline = !outline; ui.rebuild(); });
        ui.action(restrictY ? "screen.veiled.cartography.brush_floor_on" : "screen.veiled.cartography.brush_floor_off",
            () -> { restrictY = !restrictY; ui.rebuild(); });
        if (restrictY) {
            int y = ui.playerBlockY();
            ui.localField("screen.veiled.cartography.min_y", Integer.toString(y - 2), 11, CartographyWorldBrushInspector::integer);
            ui.localField("screen.veiled.cartography.max_y", Integer.toString(y + 2), 11, CartographyWorldBrushInspector::integer);
        }
        ui.action("screen.veiled.cartography.brush_start", () -> ui.checked(() -> {
            String diameter = ui.brushDiameter();
            if (!integer(diameter) || Integer.parseInt(diameter) < 1 || Integer.parseInt(diameter) > 16)
                throw new IllegalArgumentException(Component.translatable("screen.veiled.cartography.brush_diameter_invalid").getString());
            paint.setDiameter(Integer.parseInt(diameter));
            ui.startWorldBrush(new MapEditorAction.StartWorldBrush(ui.page().id(), paint.color(), paint.diameter(), outline,
                restrictY, restrictY ? ui.number("min_y") : Integer.MIN_VALUE,
                restrictY ? ui.number("max_y") : Integer.MAX_VALUE, paint.source()));
        }));
    }

    private static boolean integer(String value) {
        try { Integer.parseInt(value); return true; }
        catch (NumberFormatException failure) { return false; }
    }
}
