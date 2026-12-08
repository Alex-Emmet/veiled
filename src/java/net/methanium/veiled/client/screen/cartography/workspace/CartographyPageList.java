package net.methanium.veiled.client.screen.cartography.workspace;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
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
    @FunctionalInterface
    public interface HeaderWindows {
        HeaderWindow window(String search, int offset, int rows);
    }

    private final HeaderWindows headerWindows;

    public CartographyPageList() {
        this((HeaderWindows) null);
    }

    public CartographyPageList(BiFunction<String, Integer, HeaderWindow> headerWindows) {
        this((search, offset, rows) -> headerWindows.apply(search, offset));
    }

    public CartographyPageList(HeaderWindows headerWindows) {
        this.headerWindows = headerWindows;
    }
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
        build(bounds, font, book, selected, ignored -> validation, add, choose, rebuild, create, outgoingCount);
    }

    public void build(UiRect bounds, Font font, CartographyDefinition book, String selected,
            Function<String, CartographyValidationCache.Result> validationForPage,
            Consumer<AbstractWidget> add, Consumer<String> choose, Runnable rebuild, Runnable create,
            ToIntFunction<MapPage> outgoingCount) {
        visible.clear();
        boolean compact = bounds.height() < (create == null ? 64 : 88);
        previewRows = thumbnails && bounds.height() >= (create == null ? 86 : 110);
        if (!compact) {
            var filter = new EditBox(font, bounds.left() + 4, bounds.top() + 16, bounds.width() - 32, 18, Component.translatable("screen.veiled.cartography.search_pages"));
            filter.setMaxLength(net.methanium.veiled.map.cartography.validation.CartographyLimits.NAME_LENGTH);
            filter.setValue(search); filter.setHint(Component.translatable("screen.veiled.cartography.search_pages"));
            filter.setResponder(value -> { search = value; offset = 0; rebuild.run(); }); add.accept(filter);
            var toggle = Button.builder(Component.literal("[]"), ignored -> { thumbnails = !thumbnails; rebuild.run(); })
                .bounds(bounds.right() - 24, bounds.top() + 16, 20, 18).build();
            toggle.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.thumbnails"))); add.accept(toggle);
        }
        String query = compact ? "" : search;
        int rowHeight = previewRows ? 44 : 22, headerHeight = compact ? 16 : 38;
        int rows = Math.max(0, (bounds.height() - headerHeight - (create == null ? 4 : 28)) / rowHeight);
        int boundedRows = Math.min(rows, EditorCartographyPagesCodec.HEADER_WINDOW);
        var window = headerWindows == null ? null : headerWindows.window(query, offset, boundedRows);
        List<MapPage> entries;
        IntUnaryOperator ordinals;
        if (window == null) {
            String needle = query.toLowerCase(Locale.ROOT);
            var filtered = book.pages().stream().filter(page -> page.displayName().toLowerCase(Locale.ROOT).contains(needle)).toList();
            offset = Math.clamp(offset, 0, Math.max(0, filtered.size() - rows));
            entries = filtered.subList(offset, offset + Math.min(rows, filtered.size() - offset));
            ordinals = index -> book.indexedPages().pageOrdinal(entries.get(index).id());
        } else {
            rows = boundedRows;
            int next = Math.clamp(offset, 0, Math.max(0, window.total() - rows));
            if (next != offset) window = headerWindows.window(query, next, rows);
            offset = next;
            var headers = window.rows();
            entries = headers.subList(0, Math.min(rows, headers.size())).stream().map(EditorCartographyPagesCodec.HeaderRow::page).toList();
            ordinals = index -> headers.get(index).ordinal();
        }
        for (int i = 0; i < entries.size(); i++) {
            var page = entries.get(i);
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
            visible.add(new Row(page, row, ordinals.applyAsInt(i), thumbnail, thumbnailTransform));
            int outgoing = outgoingCount.applyAsInt(page);
            var validation = validationForPage.apply(page.id());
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
