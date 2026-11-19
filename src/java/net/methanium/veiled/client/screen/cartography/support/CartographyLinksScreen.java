package net.methanium.veiled.client.screen.cartography.support;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;

import net.methanium.veiled.client.editor.*;

import java.util.*;
import java.util.function.BiConsumer;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.*;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

/** The graph and link table are views of authored hotspots, never gameplay navigation. */
public final class CartographyLinksScreen extends Screen {
    private final Screen back;
    private final BiConsumer<String, String> choose;
    private final Map<String, MapPoint> nodes = new HashMap<>();
    private String query = "";
    private int offset;
    private long revision;
    private int graphBottom;
    private boolean rebuild;
    private final UUID session = ClientMapEditorState.view().sessionId();

    public CartographyLinksScreen(Screen back, BiConsumer<String, String> choose) {
        super(Component.translatable("screen.veiled.cartography.link_graph")); this.back = back; this.choose = choose;
    }
    public CartographyLinksScreen(Screen back, BiConsumer<String, String> choose, String initialSearch) {
        this(back, choose); query = initialSearch;
    }
    @Override protected void init() {
        var book = ClientMapEditorState.cartography(); if (book == null) return;
        revision = ClientMapEditorState.view().cartography().revision(); nodes.clear();
        Set<String> reachable = CartographyValidator.reachablePages(book);
        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose()).bounds(width - 76, 8, 68, 20).build());
        var search = new EditBox(font, 8, 8, Math.max(80, width - 92), 20, Component.translatable("screen.veiled.cartography.search_links"));
        search.setValue(query); search.setHint(Component.translatable("screen.veiled.cartography.search_links"));
        search.setResponder(value -> { query = value; offset = 0; rebuild = true; }); addRenderableWidget(search);
        int columns = Math.min(4, book.pages().size()), rows = (book.pages().size() + columns - 1) / columns;
        graphBottom = Math.min(height / 2, 40 + rows * 24);
        int cellWidth = (width - 16) / columns, cellHeight = Math.max(12, (graphBottom - 36) / rows);
        for (int i = 0; i < book.pages().size(); i++) {
            var page = book.pages().get(i); int x = 8 + i % columns * cellWidth, y = 36 + i / columns * cellHeight;
            nodes.put(page.id(), new MapPoint(x + cellWidth / 2.0, y + 9));
            long incoming = book.pages().stream().flatMap(p -> p.hotspots().stream()).filter(h -> h.action() instanceof MapHotspotAction.OpenPage link && link.pageId().equals(page.id())).count();
            boolean unreachable = !reachable.contains(page.id());
            var button = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(page.displayName() + (unreachable ? " !" : ""), cellWidth - 16)),
                ignored -> select(page.id(), null)).bounds(x + 3, y, cellWidth - 6, Math.min(20, cellHeight - 1)).build());
            button.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.page_link_counts", page.displayName(), incoming, page.hotspots().size())));
        }
        record Entry(MapPage page, MapHotspot hotspot) {}
        var entries = new ArrayList<Entry>();
        for (var page : book.pages()) for (var hotspot : page.hotspots()) {
            var link = (MapHotspotAction.OpenPage) hotspot.action(); var target = book.page(link.pageId());
            String text = page.displayName() + " " + hotspot.label() + " " + (target == null ? "?" : target.displayName());
            if (text.toLowerCase(Locale.ROOT).contains(query.toLowerCase(Locale.ROOT))) entries.add(new Entry(page, hotspot));
        }
        int visible = Math.max(0, (height - graphBottom - 44) / 24); offset = Math.clamp(offset, 0, Math.max(0, entries.size() - visible));
        for (int i = offset; i < Math.min(entries.size(), offset + visible); i++) {
            var entry = entries.get(i); var link = (MapHotspotAction.OpenPage) entry.hotspot().action(); var target = book.page(link.pageId());
            boolean reciprocal = target != null && target.hotspots().stream().anyMatch(h -> h.action() instanceof MapHotspotAction.OpenPage reverse && reverse.pageId().equals(entry.page().id()));
            String text = Component.translatable("screen.veiled.cartography.link_detail", entry.page().displayName(), entry.hotspot().label(), target == null ? "?" : target.displayName(),
                "%.1f".formatted(link.focus().x()), "%.1f".formatted(link.focus().y()), entry.hotspot().priority(),
                Component.translatable(reciprocal ? "screen.veiled.cartography.return_link" : "screen.veiled.cartography.one_way")).getString();
            var button = addRenderableWidget(Button.builder(Component.literal(font.plainSubstrByWidth(text, width - 32)), ignored -> select(entry.page().id(), entry.hotspot().id()))
                .bounds(8, graphBottom + 24 + (i - offset) * 24, width - 16, 20).build());
            button.setTooltip(Tooltip.create(Component.literal(text)));
        }
    }
    private void select(String page, String hotspot) { choose.accept(page, hotspot); minecraft.gui.setScreen(back); }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        offset = Math.max(0, offset - (int) vertical); rebuildWidgets(); return true;
    }
    @Override public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)) { minecraft.gui.setScreen(null); return; }
        if (!view.cartography().configured()) { onClose(); return; }
        if (rebuild || view.cartography().revision() != revision && ClientMapEditorState.cartographyReady()) {
            boolean searchFocused = getFocused() instanceof EditBox; rebuild = false; rebuildWidgets();
            if (searchFocused) for (var child : children()) if (child instanceof EditBox) { setFocused(child); break; }
        }
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        graphics.fill(0, 32, width, graphBottom + 2, 0xDD1C211D);
        graphics.enableScissor(0, 32, width, graphBottom + 2);
        var book = ClientMapEditorState.cartography();
        if (book != null) {
            var links = book.pages().stream().flatMap(page -> page.hotspots().stream()
                .map(hotspot -> new Edge(page.id(), hotspot))).toList();
            var counts = new HashMap<String, Integer>();
            for (var edge : links) {
                var link = (MapHotspotAction.OpenPage) edge.hotspot().action();
                counts.merge(edge.source() + ">" + link.pageId(), 1, Integer::sum);
            }
            var drawn = new HashMap<String, Integer>();
            for (var edge : links) {
                var link = (MapHotspotAction.OpenPage) edge.hotspot().action();
                var from = nodes.get(edge.source()); var to = nodes.get(link.pageId());
                if (from == null || to == null) continue;
                String key = edge.source() + ">" + link.pageId();
                int ordinal = drawn.merge(key, 1, Integer::sum) - 1;
                double dx = to.x() - from.x(), dy = to.y() - from.y(), length = Math.hypot(dx, dy);
                if (length < 1) continue;
                double spacing = (ordinal - (counts.get(key) - 1) / 2.0) * 4;
                double offsetX = -dy / length * spacing, offsetY = dx / length * spacing;
                var start = new MapPoint(from.x() + offsetX, from.y() + offsetY);
                var end = new MapPoint(to.x() + offsetX, to.y() + offsetY);
                MapCanvasRenderer.line(graphics, start, end, 0xAA73A9BB);
                var tip = new MapPoint(start.x() + dx * 0.62, start.y() + dy * 0.62);
                var base = new MapPoint(start.x() + dx * 0.52, start.y() + dy * 0.52);
                double wingX = -dy / length * 3, wingY = dx / length * 3;
                MapCanvasRenderer.line(graphics, tip, new MapPoint(base.x() + wingX, base.y() + wingY), 0xAA73A9BB);
                MapCanvasRenderer.line(graphics, tip, new MapPoint(base.x() - wingX, base.y() - wingY), 0xAA73A9BB);
            }
        }
        graphics.disableScissor(); super.extractRenderState(graphics, x, y, delta);
        graphics.text(font, Component.translatable("screen.veiled.cartography.link_graph_help"), 8, graphBottom + 8, 0xFFDCCDA7, false);
    }
    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public boolean isPauseScreen() { return false; }
    private record Edge(String source, MapHotspot hotspot) {}
}
