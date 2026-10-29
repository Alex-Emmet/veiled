package net.methanium.veiled.client.screen;

import com.mojang.blaze3d.platform.InputConstants;

import java.util.*;
import net.methanium.veiled.client.*;
import net.methanium.veiled.map.cartography.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class MapViewerScreen extends Screen {
    private final LetterPaperRenderer paper = new LetterPaperRenderer();
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private final Deque<String> history = new ArrayDeque<>();
    private final String identity = ClientCartographyState.identity();
    private String pageId;
    private boolean panning, followPlayer;
    private int viewportWidth, viewportHeight;
    private final CartographyPageList pages = new CartographyPageList();
    private boolean showPages, showHotspots, rebuildPages;
    private int connectionOffset;
    record Connection(String pageId, MapPoint focus, boolean outgoing) {}
    static List<Connection> connections(CartographyDefinition book, String pageId) {
        var result = new LinkedHashMap<String, Connection>();
        for (var page : book.pages()) for (var hotspot : page.hotspots()) {
            if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || page.id().equals(link.pageId())) continue;
            if (page.id().equals(pageId)) result.putIfAbsent("to:" + link.pageId(), new Connection(link.pageId(), link.focus(), true));
            else if (link.pageId().equals(pageId)) result.putIfAbsent("from:" + page.id(), new Connection(page.id(), MapPolygons.interiorPoint(hotspot.polygon()), false));
        }
        return List.copyOf(result.values());
    }

    public MapViewerScreen() { super(Component.translatable("screen.veiled.map.title")); }
    private UiRect pageBounds() { return new UiRect(8, 36, Math.min(160, width / 2), height - 36); }
    private UiRect connectionBounds() { var bounds = pageBounds(); return new UiRect(bounds.left(), (bounds.top() + bounds.bottom()) / 2, bounds.right(), bounds.bottom()); }
    private UiRect paperBounds() { return new UiRect(showPages ? pageBounds().right() + 6 : 8, 36, width - 8, height - 36); }
    private UiRect viewport() { return new UiRect(paperBounds().left() + 12, 68, width - 26, height - 54); }
    private MapPage page() { var book = ClientCartographyState.book(); return book == null ? null : book.page(pageId); }
    private MapCanvasTransform transform() { return transforms.computeIfAbsent(pageId, ignored -> fit()); }
    private MapCanvasTransform fit() {
        var bounds = viewport(); var page = page();
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left(), bounds.top(), bounds.width(), bounds.height());
    }

    @Override protected void init() {
        if (!available()) { onClose(); return; }
        if (viewportWidth != width || viewportHeight != height) transforms.clear();
        viewportWidth = width; viewportHeight = height;
        if (pageId == null) locate(false);
        button("screen.veiled.map.back", 8, height - 28, Math.min(120, width / 4), () -> { if (!history.isEmpty()) openPage(history.pop(), null, false); });
        button("screen.veiled.map.locate", width / 2 - 60, height - 28, 120, () -> locate(true));
        button("screen.veiled.map.fit", width - 112, height - 28, 104, () -> transforms.put(pageId, fit()));
        button("gui.veiled.back", width - 80, 8, 72, this::onClose);
        button("screen.veiled.map.pages", 8, 8, Math.min(160, width - 188), () -> { showPages = !showPages; transforms.clear(); rebuildWidgets(); });
        button(showHotspots ? "screen.veiled.map.links_on" : "screen.veiled.map.links_off", Math.min(172, width - 172), 8, 80,
            () -> { showHotspots = !showHotspots; rebuildWidgets(); });
        if (width >= 430) button(followPlayer ? "screen.veiled.map.follow_on" : "screen.veiled.map.follow_off", width - 166, 8, 80,
            () -> { followPlayer = !followPlayer; if (followPlayer) locate(true); rebuildWidgets(); });
        if (showPages) {
            var bounds = pageBounds(); var connections = connectionBounds();
            pages.build(new UiRect(bounds.left(), bounds.top(), bounds.right(), connections.top() - 4), font, ClientCartographyState.book(), pageId,
                widget -> addRenderableWidget(widget), id -> { openPage(id, null, true); rebuildWidgets(); }, () -> rebuildPages = true, null);
            var links = connections(ClientCartographyState.book(), pageId);
            int visible = Math.max(0, (connections.height() - 20) / 22);
            connectionOffset = Math.clamp(connectionOffset, 0, Math.max(0, links.size() - visible));
            for (int i = connectionOffset; i < Math.min(links.size(), connectionOffset + visible); i++) {
                var link = links.get(i); var target = ClientCartographyState.book().page(link.pageId());
                var label = Component.literal((link.outgoing() ? "> " : "< ") + target.displayName());
                var button = addRenderableWidget(Button.builder(label, ignored -> openPage(link.pageId(), link.focus(), true))
                    .bounds(connections.left(), connections.top() + 20 + (i - connectionOffset) * 22, connections.width(), 20).build());
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(link.outgoing()
                    ? page().displayName() + " -> " + target.displayName() : target.displayName() + " -> " + page().displayName())));
            }
        }
    }
    private void button(String key, int x, int y, int w, Runnable action) {
        addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, w, 20).build());
    }
    private void locate(boolean center) {
        var player = minecraft.player; var book = ClientCartographyState.book();
        if (player == null || book == null) return;
        String resolved = MapPageResolver.resolveOnOpen(book, ClientCartographyState.lastPage(), player.getX(), player.getY(), player.getZ());
        var target = book.page(resolved);
        var marker = MapPlayerMarker.of(target, player.getX(), player.getY(), player.getZ(), player.getYRot());
        openPage(resolved, center ? marker.position() : null, false);
    }
    private void openPage(String id, MapPoint focus, boolean remember) {
        if (ClientCartographyState.book().page(id) == null) return;
        if (remember && pageId != null && !pageId.equals(id)) history.push(pageId);
        if (remember) followPlayer = false;
        if (!id.equals(pageId)) rebuildPages = true;
        pageId = id; ClientCartographyState.lastPage(id);
        if (focus != null) {
            var bounds = viewport();
            transforms.put(id, transform().center(focus, (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0));
        }
    }
    private boolean available() {
        return identity.equals(ClientCartographyState.identity()) && minecraft.player != null && minecraft.level != null
            && ClientGameState.inGame() && ClientCartographyState.availableFor(ClientGameState.view().matchId(), minecraft.level.dimension().identifier().toString());
    }
    @Override public void tick() {
        if (!available()) { minecraft.gui.setScreen(null); return; }
        if (followPlayer) locate(true);
        if (rebuildPages) {
            rebuildPages = false; rebuildWidgets();
            for (var child : children()) if (child instanceof net.minecraft.client.gui.components.EditBox box) { setFocused(box); break; }
        }
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (page() != null && viewport().contains(event.x(), event.y())) {
            if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE) { panning = true; followPlayer = false; return true; }
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                var point = transform().toCanvas(event.x(), event.y());
                var hotspot = CartographyValidator.inside(page(), point) ? MapPolygons.hit(page().hotspots(), point) : null;
                if (hotspot != null) {
                    switch (hotspot.action()) { case MapHotspotAction.OpenPage action -> openPage(action.pageId(), action.focus(), true); }
                    return true;
                }
            }
        }
        return super.mouseClicked(event, doubleClick);
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning) { transforms.put(pageId, transform().pan(dx, dy)); return true; }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) { panning = false; return super.mouseReleased(event); }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (showPages && connectionBounds().contains(x, y)) { connectionOffset = Math.max(0, connectionOffset - (int) vertical); rebuildWidgets(); return true; }
        if (showPages && pageBounds().contains(x, y)) { pages.offset = Math.max(0, pages.offset - (int) vertical); rebuildWidgets(); return true; }
        if (page() != null && viewport().contains(x, y)) { followPlayer = false; transforms.put(pageId, transform().zoom(x, y, Math.pow(1.15, vertical))); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        var page = page(); if (page == null) return;
        paper.extract(graphics, paperBounds(), (identity + pageId).hashCode(), false, false);
        var bounds = viewport(); graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        var hovered = bounds.contains(mouseX, mouseY) ? MapPolygons.hit(page.hotspots(), transform().toCanvas(mouseX, mouseY)) : null;
        MapCanvasRenderer.render(graphics, page, transform(), new MapRenderOptions(showHotspots, hovered == null ? null : hovered.id(), null, List.of(), minecraft.player), bounds);
        graphics.disableScissor();
        graphics.centeredText(font, Component.literal(page.displayName()), width / 2, 54, 0xFF4C3627);
        if (showPages) graphics.text(font, font.plainSubstrByWidth(Component.translatable("screen.veiled.map.connections").getString(), connectionBounds().width()),
            connectionBounds().left(), connectionBounds().top() + 4, 0xFFDCCDA7, false);
        if (bounds.contains(mouseX, mouseY)) {
            var hotspot = MapPolygons.hit(page.hotspots(), transform().toCanvas(mouseX, mouseY));
            if (hotspot != null) graphics.setTooltipForNextFrame(font, Component.literal(hotspot.label()), mouseX, mouseY);
            else if (minecraft.player != null) {
                var player = minecraft.player;
                var marker = MapPlayerMarker.of(page, player.getX(), player.getY(), player.getZ(), player.getYRot());
                var position = MapCanvasRenderer.markerPosition(page, transform(), marker);
                if (Math.hypot(position.x() - mouseX, position.y() - mouseY) <= 8)
                    graphics.setTooltipForNextFrame(font, Component.translatable(switch (marker.presence()) {
                        case INSIDE -> "screen.veiled.map.marker_inside";
                        case OUTSIDE -> "screen.veiled.map.marker_other_level";
                        case UNCONFIGURED -> "screen.veiled.map.marker_unconfigured";
                    }), mouseX, mouseY);
            }
        }
    }
    @Override public boolean isPauseScreen() { return false; }
}
