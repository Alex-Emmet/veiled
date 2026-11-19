package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;

import java.util.UUID;
import net.methanium.veiled.map.authoring.MapEditorAction;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPageWindow;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.minecraft.network.chat.Component;

final class CartographyPageInspector {
    enum PageMode { EDIT, CREATE }
    private record DimensionsBaseline(int width, int height) {}
    private record PageWindowBaseline(int width, int height, MapProjection projection) {}

    private final PageInspectorContext ui;
    private final CartographyPageBoundsController bounds = new CartographyPageBoundsController();
    private boolean editingBounds;
    private boolean discardOutside;
    private String creatingPageId;
    private CartographyInspectorFields.Binding windowForm;

    CartographyPageInspector(PageInspectorContext ui) { this.ui = ui; }

    void build(PageMode mode) {
        MapPage page = ui.page();
        if (page == null) return;
        if (mode == PageMode.CREATE) {
            buildCreate(page);
            return;
        }

        buildRename(page);
        var dimensions = ui.fields().bind(
            new CartographyEditorForms.FormKey(page.id(), "PAGE_DIMENSIONS", null),
            new DimensionsBaseline(page.width(), page.height()), ui.cartographyRevision());
        dimensions.field("screen.veiled.cartography.page_width", Integer.toString(page.width()), 8,
            CartographyPageInspector::positiveDimension);
        dimensions.field("screen.veiled.cartography.page_height", Integer.toString(page.height()), 8,
            CartographyPageInspector::positiveDimension);
        ui.action("screen.veiled.cartography.dimensions", () -> ui.checked(() -> dimensions.apply(
            new MapEditorAction.SetPageDimensions(page.id(), dimensions.number("screen.veiled.cartography.page_width"),
                dimensions.number("screen.veiled.cartography.page_height")), () -> {})));

        buildPageWindow(page);
        buildPageOperations(page);
    }

    private void buildCreate(MapPage page) {
        if (creatingPageId == null) creatingPageId = UUID.randomUUID().toString();
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(null, "PAGE_CREATE", null),
            "PAGE_CREATE", ui.cartographyRevision());
        form.field("screen.veiled.cartography.page_name", "", CartographyLimits.NAME_LENGTH, text -> !text.isBlank());
        form.field("screen.veiled.cartography.page_width", Integer.toString(page.width()), 8, CartographyPageInspector::positiveDimension);
        form.field("screen.veiled.cartography.page_height", Integer.toString(page.height()), 8, CartographyPageInspector::positiveDimension);
        form.field("screen.veiled.cartography.origin_x", ui.playerX(), 32, CartographyPageInspector::finite);
        form.field("screen.veiled.cartography.origin_z", ui.playerZ(), 32, CartographyPageInspector::finite);
        form.field("screen.veiled.cartography.blocks_per_pixel", "1", 24,
            text -> finite(text) && Double.parseDouble(text) > 0);
        ui.caption(Component.translatable("screen.veiled.cartography.origin_center").getString());
        ui.action("screen.veiled.cartography.add_page", () -> ui.checked(() -> {
            double scale = 1 / form.decimal("screen.veiled.cartography.blocks_per_pixel");
            if (!Double.isFinite(scale) || scale <= 0) throw new IllegalArgumentException("Blocks per pixel must be positive");
            MapProjection projection = new MapProjection(form.decimal("screen.veiled.cartography.origin_x"),
                form.decimal("screen.veiled.cartography.origin_z"),
                form.number("screen.veiled.cartography.page_width") / 2.0,
                form.number("screen.veiled.cartography.page_height") / 2.0, scale, scale);
            form.apply(new MapEditorAction.AddPage(creatingPageId,
                form.value("screen.veiled.cartography.page_name"),
                form.number("screen.veiled.cartography.page_width"),
                form.number("screen.veiled.cartography.page_height"), projection),
                () -> { ui.setNewPageId(creatingPageId); creatingPageId = null; });
        }));
    }

    private void buildRename(MapPage page) {
        var form = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PAGE_RENAME", null),
            page.displayName(), ui.cartographyRevision());
        form.field("screen.veiled.cartography.page_name", page.displayName(), CartographyLimits.NAME_LENGTH,
            text -> !text.isBlank());
        ui.action("screen.veiled.cartography.rename_page", () -> ui.checked(() -> form.apply(
            new MapEditorAction.RenamePage(page.id(), form.value("screen.veiled.cartography.page_name")), () -> {})));
    }

    private void buildPageWindow(MapPage page) {
        windowForm = ui.fields().bind(new CartographyEditorForms.FormKey(page.id(), "PAGE_WINDOW", null),
            new PageWindowBaseline(page.width(), page.height(), page.projection()), ui.cartographyRevision());
        var form = windowForm;
        ui.caption(Component.translatable("screen.veiled.cartography.resize_warning").getString());
        ui.action(editingBounds ? "screen.veiled.cartography.page_bounds_finish" : "screen.veiled.cartography.page_bounds_begin", () -> {
            editingBounds = !editingBounds;
            bounds.cancel();
            ui.rebuild();
        });
        ui.action("screen.veiled.cartography.crop", () -> ui.checked(() -> ui.confirmResize(
            MapEditorAction.SetPageDimensions.Mode.CROP, form)));
        ui.action("screen.veiled.cartography.resample", () -> ui.checked(() -> ui.confirmResize(
            MapEditorAction.SetPageDimensions.Mode.RESAMPLE, form)));
        ui.caption(Component.translatable("screen.veiled.cartography.page_area").getString());
        form.field("screen.veiled.cartography.page_left", "0", 12, CartographyPageInspector::integer);
        form.field("screen.veiled.cartography.page_top", "0", 12, CartographyPageInspector::integer);
        form.field("screen.veiled.cartography.page_right", Integer.toString(page.width()), 12, CartographyPageInspector::integer);
        form.field("screen.veiled.cartography.page_bottom", Integer.toString(page.height()), 12, CartographyPageInspector::integer);
        ui.action(discardOutside ? "screen.veiled.cartography.discard_outside_on" : "screen.veiled.cartography.discard_outside_off",
            () -> { discardOutside = !discardOutside; ui.rebuild(); });
        ui.action("screen.veiled.cartography.apply_page_area", () -> ui.checked(() -> ui.confirmPageWindow(
            new MapPageWindow(form.number("screen.veiled.cartography.page_left"),
                form.number("screen.veiled.cartography.page_top"),
                form.number("screen.veiled.cartography.page_right"),
                form.number("screen.veiled.cartography.page_bottom")), discardOutside, form)));
    }

    private void buildPageOperations(MapPage page) {
        ui.action("screen.veiled.cartography.duplicate_page", () -> {
            String id = UUID.randomUUID().toString();
            String name = page.displayName().substring(0,
                Math.min(page.displayName().length(), CartographyLimits.NAME_LENGTH - 5)) + " copy";
            if (ui.submit(new MapEditorAction.DuplicateMapPage(page.id(), id, name))) ui.setNewPageId(id);
        });
        int pageIndex = ui.pageIndex(page);
        if (pageIndex > 0) ui.action("screen.veiled.cartography.page_earlier",
            () -> ui.submit(new MapEditorAction.MoveMapPage(page.id(), pageIndex - 1)));
        if (pageIndex + 1 < ui.definition().pages().size()) ui.action("screen.veiled.cartography.page_later",
            () -> ui.submit(new MapEditorAction.MoveMapPage(page.id(), pageIndex + 1)));
        ui.action("screen.veiled.cartography.copy_drawing", ui::startCopy);
        ui.action("screen.veiled.cartography.remove_page", () -> ui.removePage(page));
        if (ui.hasIncomingLinks(page.id())) {
            ui.action("screen.veiled.cartography.inspect_incoming_links", () -> ui.inspectIncomingLinks(page));
            ui.action("screen.veiled.cartography.redirect_incoming_links", () -> ui.startRedirect(page));
        }
    }

    boolean editingBounds() { return editingBounds; }
    boolean discardOutside() { return discardOutside; }
    MapPageWindow boundsPreview() { return bounds.preview(); }
    boolean beginBounds(MapPage page, MapCanvasTransform transform, double x, double y) {
        if (!editingBounds || windowForm == null || windowForm.pending()) return false;
        return bounds.begin(page, transform, x, y);
    }
    void updateWindowDraft(MapPageWindow window) {
        if (windowForm == null || windowForm.pending()) return;
        windowForm.set("screen.veiled.cartography.page_left", Integer.toString(window.left()));
        windowForm.set("screen.veiled.cartography.page_top", Integer.toString(window.top()));
        windowForm.set("screen.veiled.cartography.page_right", Integer.toString(window.right()));
        windowForm.set("screen.veiled.cartography.page_bottom", Integer.toString(window.bottom()));
    }
    boolean draggingBounds() { return bounds.dragging(); }
    MapPageWindow dragBounds(MapCanvasTransform transform, double x, double y) { return bounds.drag(transform, x, y); }
    MapPageWindow finishBounds() { return bounds.finish(); }
    MapPageWindow previewBounds() { return bounds.preview(); }
    void cancelBounds() { bounds.cancel(); }

    private static boolean positiveDimension(String text) {
        return integer(text) && Integer.parseInt(text) > 0 && Integer.parseInt(text) <= CartographyLimits.PAGE_DIMENSION;
    }
    private static boolean integer(String text) {
        try { Integer.parseInt(text); return true; }
        catch (NumberFormatException failure) { return false; }
    }
    private static boolean finite(String text) {
        try { return Double.isFinite(Double.parseDouble(text)); }
        catch (NumberFormatException failure) { return false; }
    }
}
