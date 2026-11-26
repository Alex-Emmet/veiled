package net.methanium.veiled.client.screen.cartography.support;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.BiConsumer;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkGraph;
import net.methanium.veiled.network.codec.cartography.EditorCartographyQueryCodec.LinkRow;
import net.methanium.veiled.network.payload.cartography.EditorCartographyQueries;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.components.EditBox;
import net.minecraft.client.gui.components.Tooltip;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.network.chat.Component;

public final class CartographyLinksScreen extends Screen {
    private final Screen back;
    private final BiConsumer<String, String> choose;
    private final UUID session = ClientMapEditorState.view().sessionId();
    private final Map<String, MapPoint> nodes = new HashMap<>();

    private String query;
    private int offset;
    private int maximumOffset;
    private long revision;
    private long delivery;
    private int graphBottom;
    private boolean rebuild;
    private LinkGraph graph;

    public CartographyLinksScreen(Screen back, BiConsumer<String, String> choose) {
        this(back, choose, "");
    }

    public CartographyLinksScreen(Screen back, BiConsumer<String, String> choose, String initialSearch) {
        super(Component.translatable("screen.veiled.cartography.link_graph"));
        this.back = back;
        this.choose = choose;
        query = initialSearch.substring(0, Math.min(initialSearch.length(), CartographyLimits.NAME_LENGTH));
    }

    @Override protected void init() {
        var book = ClientMapEditorState.cartography();
        if (book == null || book.pages().isEmpty()) return;
        revision = ClientMapEditorState.view().cartography().revision();
        delivery = ClientMapEditorState.cartographyLinkGeneration();
        nodes.clear();
        graph = ClientMapEditorState.cartographyGraph(book.basePageId());

        addRenderableWidget(Button.builder(Component.translatable("gui.veiled.back"), ignored -> onClose())
            .bounds(width - 76, 8, 68, 20).build());
        var search = new EditBox(font, 8, 8, Math.max(80, width - 92), 20,
            Component.translatable("screen.veiled.cartography.search_links"));
        search.setMaxLength(CartographyLimits.NAME_LENGTH);
        search.setValue(query);
        search.setHint(Component.translatable("screen.veiled.cartography.search_links"));
        search.setResponder(value -> {
            query = value;
            offset = maximumOffset = 0;
            rebuild = true;
        });
        addRenderableWidget(search);

        buildGraph(book);
        int visible = Math.clamp((height - graphBottom - 44) / 24, 0, EditorCartographyQueries.MAX_LINK_ROWS);
        var links = visible == 0 ? null : ClientMapEditorState.cartographyLinks(book.basePageId(), query, offset, visible);
        if (links == null) return;
        offset = links.offset();
        maximumOffset = Math.max(0, links.total() - visible);
        for (int row = 0; row < links.rows().size(); row++) addLink(book, links.rows().get(row), row);
    }

    private void buildGraph(CartographyDefinition book) {
        int columns = Math.min(4, book.pages().size());
        int rows = Math.ceilDiv(book.pages().size(), columns);
        graphBottom = Math.min(height / 2, 40 + rows * 24);
        int cellWidth = (width - 16) / columns;
        int cellHeight = Math.max(12, (graphBottom - 36) / rows);

        var incoming = new HashMap<String, Integer>();
        var outgoing = new HashMap<String, Integer>();
        if (graph != null) for (var pair : graph.pairs()) {
            incoming.merge(pair.targetPageId(), pair.count(), Integer::sum);
            outgoing.merge(pair.sourcePageId(), pair.count(), Integer::sum);
        }
        for (int i = 0; i < book.pages().size(); i++) {
            var page = book.pages().get(i);
            int x = 8 + i % columns * cellWidth;
            int y = 36 + i / columns * cellHeight;
            nodes.put(page.id(), new MapPoint(x + cellWidth / 2.0, y + 9));
            boolean unreachable = graph != null && !graph.reachable().contains(page.id());
            var title = font.plainSubstrByWidth(page.displayName() + (unreachable ? " !" : ""), cellWidth - 16);
            var button = addRenderableWidget(Button.builder(Component.literal(title), ignored -> select(page.id(), null))
                .bounds(x + 3, y, cellWidth - 6, Math.min(20, cellHeight - 1)).build());
            if (graph != null) {
                button.setTooltip(Tooltip.create(Component.translatable("screen.veiled.cartography.page_link_counts",
                    page.displayName(), incoming.getOrDefault(page.id(), 0), outgoing.getOrDefault(page.id(), 0))));
            }
        }
    }

    private void addLink(CartographyDefinition book, LinkRow entry, int row) {
        var source = book.page(entry.sourcePageId());
        var target = book.page(entry.targetPageId());
        if (source == null) return;

        String text = Component.translatable("screen.veiled.cartography.link_detail", source.displayName(), entry.label(),
            target == null ? "?" : target.displayName(), "%.1f".formatted(entry.focus().x()), "%.1f".formatted(entry.focus().y()),
            entry.priority(), Component.translatable(entry.reciprocal()
                ? "screen.veiled.cartography.return_link" : "screen.veiled.cartography.one_way")).getString();
        var label = Component.literal(font.plainSubstrByWidth(text, width - 32));
        var button = addRenderableWidget(Button.builder(label, ignored -> select(entry.sourcePageId(), entry.hotspotId()))
            .bounds(8, graphBottom + 24 + row * 24, width - 16, 20).build());
        button.setTooltip(Tooltip.create(Component.literal(text)));
    }

    private void select(String page, String hotspot) {
        var view = ClientMapEditorState.view();
        if (view == null || !session.equals(view.sessionId()) || view.cartography().revision() != revision
                || !ClientMapEditorState.cartographyReady()) return;
        choose.accept(page, hotspot);
        minecraft.gui.setScreen(back);
    }

    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        int next = Math.clamp(offset - (int) vertical, 0, maximumOffset);
        if (next != offset) {
            offset = next;
            rebuild = true;
        }
        return true;
    }

    @Override public void tick() {
        var view = ClientMapEditorState.view();
        if (view == null || !view.sessionId().equals(session)) {
            minecraft.gui.setScreen(null);
            return;
        }
        if (!view.cartography().configured()) {
            onClose();
            return;
        }
        if (!ClientMapEditorState.cartographyReady()) return;
        if (rebuild || delivery != ClientMapEditorState.cartographyLinkGeneration()
                || revision != view.cartography().revision()) {
            boolean searchFocused = getFocused() instanceof EditBox;
            rebuild = false;
            rebuildWidgets();
            if (searchFocused) for (var child : children()) if (child instanceof EditBox) {
                setFocused(child);
                break;
            }
        }
    }

    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int x, int y, float delta) {
        graphics.fill(0, 32, width, graphBottom + 2, 0xDD1C211D);
        graphics.enableScissor(0, 32, width, graphBottom + 2);
        if (graph != null) for (var pair : graph.pairs()) {
            var from = nodes.get(pair.sourcePageId());
            var to = nodes.get(pair.targetPageId());
            if (from != null && to != null) renderPair(graphics, from, to, pair.count());
        }
        graphics.disableScissor();
        super.extractRenderState(graphics, x, y, delta);
        String help = ClientMapEditorState.cartographyLinksFailed() ? "screen.veiled.cartography.load_failed"
            : graph == null ? "screen.veiled.map.loading" : "screen.veiled.cartography.link_graph_help";
        graphics.text(font, Component.translatable(help), 8, graphBottom + 8, 0xFFDCCDA7, false);
    }

    private static void renderPair(GuiGraphicsExtractor graphics, MapPoint from, MapPoint to, int count) {
        double dx = to.x() - from.x();
        double dy = to.y() - from.y();
        double length = Math.hypot(dx, dy);
        if (length < 1) return;

        double wingX = -dy / length * 3;
        double wingY = dx / length * 3;
        for (int ordinal = 0; ordinal < count; ordinal++) {
            double spacing = (ordinal - (count - 1) / 2.0) * 4;
            double offsetX = -dy / length * spacing;
            double offsetY = dx / length * spacing;
            var start = new MapPoint(from.x() + offsetX, from.y() + offsetY);
            var end = new MapPoint(to.x() + offsetX, to.y() + offsetY);
            MapCanvasRenderer.line(graphics, start, end, 0xAA73A9BB);
            var tip = new MapPoint(start.x() + dx * 0.62, start.y() + dy * 0.62);
            var base = new MapPoint(start.x() + dx * 0.52, start.y() + dy * 0.52);
            MapCanvasRenderer.line(graphics, tip, new MapPoint(base.x() + wingX, base.y() + wingY), 0xAA73A9BB);
            MapCanvasRenderer.line(graphics, tip, new MapPoint(base.x() - wingX, base.y() - wingY), 0xAA73A9BB);
        }
    }

    @Override public void onClose() { minecraft.gui.setScreen(back); }
    @Override public boolean isPauseScreen() { return false; }
}
