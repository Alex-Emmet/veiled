package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapRenderOptions;

import net.methanium.veiled.client.screen.widgets.UiRect;

import java.util.*;
import java.util.function.*;
import net.minecraft.client.gui.Font;
import net.minecraft.client.gui.components.*;
import net.minecraft.network.chat.Component;

/** Reusable searchable page list for navigation, link destinations and copy sources. */
public final class CartographyPageList {
    public CartographyPageList() {}
    public void scroll(double vertical) { offset = Math.max(0, offset - (int) vertical); }
    String search = "";
    int offset;
    boolean thumbnails;
    private boolean previewRows;
    BiConsumer<String, Integer> reorder;
    private String dragged;
    private record Row(MapPage page, UiRect bounds, int index, MapPage thumbnail, MapCanvasTransform thumbnailTransform) {}
    private final List<Row> visible = new ArrayList<>();

    public void build(UiRect bounds, Font font, CartographyDefinition book, String selected,
            CartographyValidationCache.Result validation,
            Consumer<AbstractWidget> add, Consumer<String> choose, Runnable rebuild, Runnable create) {
        build(bounds, font, book, selected, validation, add, choose, rebuild, create, page -> page.hotspots().size());
    }

    public void build(UiRect bounds, Font font, CartographyDefinition book, String selected,
            CartographyValidationCache.Result validation,
            Consumer<AbstractWidget> add, Consumer<String> choose, Runnable rebuild, Runnable create,
            ToIntFunction<MapPage> outgoingCount) {
        visible.clear();
        boolean compact = bounds.height() < (create == null ? 64 : 88);
        previewRows = thumbnails && bounds.height() >= (create == null ? 86 : 110);
        if (!compact) {
            var filter = new EditBox(font, bounds.left() + 4, bounds.top() + 16, bounds.width() - 32, 18, Component.translatable("screen.veiled.cartography.search_pages"));
            filter.setValue(search); filter.setHint(Component.translatable("screen.veiled.cartography.search_pages"));
            filter.setResponder(value -> { search = value; offset = 0; rebuild.run(); }); add.accept(filter);
            var toggle = Button.builder(Component.literal("[]"), ignored -> { thumbnails = !thumbnails; rebuild.run(); })
                .bounds(bounds.right() - 24, bounds.top() + 16, 20, 18).build();
            toggle.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.thumbnails"))); add.accept(toggle);
        }
        var pages = book.pages().stream().filter(page -> compact || page.displayName().toLowerCase(Locale.ROOT).contains(search.toLowerCase(Locale.ROOT))).toList();
        int rowHeight = previewRows ? 44 : 22, headerHeight = compact ? 16 : 38;
        int rows = Math.max(0, (bounds.height() - headerHeight - (create == null ? 4 : 28)) / rowHeight);
        offset = Math.clamp(offset, 0, Math.max(0, pages.size() - rows));
        for (int i = 0; i < rows && i + offset < pages.size(); i++) {
            var page = pages.get(i + offset);
            int top = bounds.top() + headerHeight + i * rowHeight;
            var row = new UiRect(bounds.left() + 4, top, bounds.right() - 4, top + rowHeight - 2);
            int previewWidth = previewRows ? 42 : 0, gripWidth = reorder == null ? 0 : 14;
            MapPage thumbnail = null; MapCanvasTransform thumbnailTransform = null;
            if (previewRows) {
                var preview = new UiRect(row.left(), row.top() + 2, row.left() + 38, row.bottom() - 2);
                thumbnail = new MapPage(page.id(), page.displayName(), page.width(), page.height(), page.projection(),
                    new MapDrawing(page.drawing().pixels(), List.of()), List.of(), List.of());
                thumbnailTransform = MapCanvasTransform.fit(page.width(), page.height(), preview.left(), preview.top(), preview.width(), preview.height());
            }
            visible.add(new Row(page, row, book.indexedPages().pageOrdinal(page.id()), thumbnail, thumbnailTransform));
            int outgoing = outgoingCount.applyAsInt(page);
            boolean invalid = validation.invalidPages().contains(page.id());
            String validationBadge = switch (validation.status()) {
                case MISSING -> " –";
                case PENDING -> " …";
                case FAILED -> " ?";
                case READY -> invalid ? " !" : "";
            };
            String validationKey = switch (validation.status()) {
                case MISSING -> "screen.veiled.cartography.page_validation_missing";
                case PENDING -> "screen.veiled.cartography.page_validation_pending";
                case FAILED -> "screen.veiled.cartography.page_validation_failed";
                case READY -> invalid ? "screen.veiled.cartography.page_issue_badge" : null;
            };
            String name = (page.id().equals(selected) ? "> " : "") + page.displayName()
                + (page.id().equals(book.basePageId()) ? " *" : "") + "  >" + outgoing;
            int textWidth = Math.max(1, bounds.width() - 18 - previewWidth - gripWidth - font.width(validationBadge));
            var label = Component.literal(font.plainSubstrByWidth(name, textWidth) + validationBadge);
            var button = Button.builder(label, ignored -> choose.accept(page.id()))
                .bounds(row.left() + previewWidth, row.top(), row.width() - previewWidth - gripWidth, row.height()).build();
            button.active = !page.id().equals(selected);
            button.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.page_metadata", page.displayName(), outgoing,
                page.id().equals(book.basePageId()) ? Component.translatable("screen.veiled.cartography.page_base_badge").getString() : "",
                validationKey != null ? Component.translatable(validationKey).getString() : "")));
            add.accept(button);
        }
        if (create != null) add.accept(Button.builder(Component.translatable("screen.veiled.cartography.add_page"), ignored -> create.run())
            .bounds(bounds.left() + 4, bounds.bottom() - 24, bounds.width() - 8, 20).build());
    }
    boolean beginDrag(double x, double y) {
        if (reorder == null) return false;
        for (var row : visible) if (row.bounds().contains(x, y) && x >= row.bounds().right() - 14) { dragged = row.page().id(); return true; }
        return false;
    }
    boolean endDrag(double x, double y) {
        if (dragged == null) return false;
        String id = dragged; dragged = null;
        for (var row : visible) if (row.bounds().contains(x, y)) { reorder.accept(id, row.index()); break; }
        return true;
    }
    public void extract(net.minecraft.client.gui.GuiGraphicsExtractor graphics, Font font) {
        for (var row : visible) {
            var bounds = row.bounds();
            if (previewRows) {
                var preview = new UiRect(bounds.left(), bounds.top() + 2, bounds.left() + 38, bounds.bottom() - 2);
                graphics.fill(preview.left(), preview.top(), preview.right(), preview.bottom(), 0xFFFCFCF2);
                MapCanvasRenderer.render(graphics, row.thumbnail(), row.thumbnailTransform(),
                    new MapRenderOptions(false, null, null, List.of(), null), preview);
            }
            if (reorder != null) graphics.text(font, "::", bounds.right() - 12, bounds.top() + 6, row.page().id().equals(dragged) ? 0xFFE46820 : 0xFFDCCDA7, false);
        }
    }
}
