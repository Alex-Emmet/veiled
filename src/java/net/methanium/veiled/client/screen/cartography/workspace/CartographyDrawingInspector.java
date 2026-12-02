package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.editing.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.Comparator;
import java.util.HashMap;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.minecraft.network.chat.Component;

final class CartographyDrawingInspector {
    private final DrawingInspectorContext ui;

    CartographyDrawingInspector(DrawingInspectorContext ui) { this.ui = ui; }

    void build(UiRect bounds) {
        CartographyPaintSettings paint = ui.paint();
        ui.caption(Component.translatable("screen.veiled.cartography." + ui.toolName()).getString());
        ui.colorSlot(CartographyPaintSettings.Slot.PRIMARY, paint.primary());
        ui.colorSlot(CartographyPaintSettings.Slot.SECONDARY, paint.secondary());
        ui.action("screen.veiled.cartography.swap_colors", () -> { paint.swap(); ui.rebuild(); });
        boolean surface = paint.source() == net.methanium.veiled.map.cartography.editing.CartographyPaintSource.SURFACE;
        String sourceKey = surface ? "screen.veiled.cartography.paint_source_surface"
            : "screen.veiled.cartography.paint_source_manual";
        ui.actionLiteral(Component.translatable(sourceKey).getString(), () -> {
            ui.setPaintSource(surface ? net.methanium.veiled.map.cartography.editing.CartographyPaintSource.MANUAL
                : net.methanium.veiled.map.cartography.editing.CartographyPaintSource.SURFACE);
            ui.rebuild();
        });
        if (surface) ui.caption(Component.translatable("screen.veiled.cartography.surface_color_hint").getString());
        ui.action("screen.veiled.cartography.eyedropper", ui::setEyedropper);
        ui.action("screen.veiled.cartography.map_palette", () -> {
            ui.setPaletteVisible(!ui.paletteVisible());
            ui.rebuild();
        });
        if (ui.paletteVisible()) buildPalette(bounds);
        ui.action(ui.gridVisible() ? "screen.veiled.cartography.grid_visible" : "screen.veiled.cartography.grid_hidden",
            ui::toggleGrid);
        ui.addGridOpacity();
        if (ui.polygonPending()) {
            ui.action("screen.veiled.cartography.confirm_polygon", ui::finishPolygon);
            ui.action("screen.veiled.cartography.cancel_polygon", ui::cancelPolygon);
        }
    }

    private void buildPalette(UiRect bounds) {
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(null, "PALETTE", null),
            ui.palette(), ui.cartographyRevision());
        form.field("screen.veiled.cartography.palette_name", "", CartographyLimits.NAME_LENGTH, value -> true);
        var replacement = new HashMap<>(ui.palette());
        ui.action("screen.veiled.cartography.palette_save", () -> ui.checked(() -> {
            String name = form.value("screen.veiled.cartography.palette_name");
            if (name == null || name.isBlank()) throw new IllegalArgumentException(
                Component.translatable("screen.veiled.cartography.required").getString());
            replacement.put(name, ui.paint().color());
            form.apply(new MapEditorAction.SetMapPalette(replacement), () -> {});
        }));
        ui.action("screen.veiled.cartography.palette_remove", () -> {
            replacement.remove(form.value("screen.veiled.cartography.palette_name"));
            form.apply(new MapEditorAction.SetMapPalette(replacement), () -> {});
        });
        ui.palette().entrySet().stream().sorted(Comparator.comparing(java.util.Map.Entry::getKey)).forEach(entry -> {
            ui.actionLiteral(entry.getKey() + " #%06X".formatted(entry.getValue() & 0xFFFFFF),
                () -> ui.assignPalette(entry.getKey(), entry.getValue(), CartographyPaintSettings.Slot.PRIMARY));
        });
    }
}
