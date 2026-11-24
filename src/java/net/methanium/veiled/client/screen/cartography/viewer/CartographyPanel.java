package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;
import net.methanium.veiled.map.cartography.validation.*;
import net.methanium.veiled.client.screen.cartography.support.CartographyEditorJobs;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache;
import net.methanium.veiled.client.screen.cartography.workspace.CartographyPageList;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasRenderer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapRenderOptions;
import net.methanium.veiled.client.screen.cartography.render.MapPaperRenderer;

import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewerLayout;

import net.methanium.veiled.client.cartography.*;
import net.methanium.veiled.client.session.*;

import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.network.view.LobbyDestinationView;
import net.methanium.veiled.network.payload.spatial.LobbyTutorialStatusPayload.Status;

import com.mojang.blaze3d.platform.InputConstants;

import java.util.*;
import net.methanium.veiled.client.*;
import net.minecraft.client.gui.GuiGraphicsExtractor;
import net.minecraft.client.gui.components.Button;
import net.minecraft.client.gui.screens.Screen;
import net.minecraft.client.input.MouseButtonEvent;
import net.minecraft.network.chat.Component;

public final class CartographyPanel extends ReferencePanel {
    private final MapPaperRenderer paper = new MapPaperRenderer();
    private final Map<String, MapCanvasTransform> transforms = new HashMap<>();
    private final Deque<String> history = new ArrayDeque<>();
    private final CartographyViewSource source;
    private final String identity;
    private final Screen returnScreen;
    private final Screen shell;
    private String pageId;
    private boolean panning, followPlayer;
    private UiRect previousViewport;
    private Button backButton;
    private final CartographyPageList pages = new CartographyPageList();
    private CartographyEditorJobs validationJobs;
    private CartographyValidationCache validation;
    private boolean showPages, showHotspots, rebuildPages;
    private CartographyViewerLayout layout;
    private int connectionOffset;
    private List<LobbyDestinationView> destinations = List.of();
    private String selectedDestination;
    private Status tutorialStatus = Status.UNAVAILABLE;
    private boolean showDestinations;
    private int destinationOffset;
    private boolean embedded;
    private boolean showConnections;
    public void initInBody(int width, int bodyHeight) {
        embedded = true;
        init(width, bodyHeight);
    }
    record Connection(String pageId, MapPoint focus, boolean outgoing, String label) {}
    static List<Connection> connections(CartographyDefinition book, String pageId) {
        var result = new ArrayList<Connection>();
        for (var page : book.pages()) for (var hotspot : page.hotspots()) {
            if (!(hotspot.action() instanceof MapHotspotAction.OpenPage link) || book.page(link.pageId()) == null) continue;
            if (page.id().equals(pageId)) result.add(new Connection(link.pageId(), link.focus(), true, hotspot.label()));
            else if (link.pageId().equals(pageId)) result.add(new Connection(page.id(), MapPolygons.interiorPoint(hotspot.polygon()), false, hotspot.label()));
        }
        return List.copyOf(result);
    }

    public CartographyPanel(Screen shell) { this(new GameplaySource(), shell, null); }
    public static CartographyPanel catalogue(CartographyDefinition document, String previewDigest, Screen returnScreen) {
        net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireHash(previewDigest);
        return new CartographyPanel(new CatalogueSource(Objects.requireNonNull(document), previewDigest), null, returnScreen);
    }

    private record CatalogueSource(CartographyDefinition document, String identity) implements CartographyViewSource {
        @Override public String initialPageId() { return document.basePageId(); }
        @Override public WorldPosition worldPosition() { return null; }
        @Override public boolean allowAnnotations() { return false; }
        @Override public boolean available() { return true; }
        @Override public void rememberPage(String pageId) {}
    }
    public CartographyPanel(CartographyDefinition document, String initialPageId, CartographyViewSource.WorldPosition position, Screen shell, Screen returnScreen) {
        this(new SnapshotSource(document, initialPageId, position), shell, returnScreen);
    }
    public CartographyPanel(CartographyViewSource source, Screen shell, Screen returnScreen) {
        super(Component.translatable("screen.veiled.map.title"));
        this.shell = shell == null ? this : shell;
        this.source = source; this.returnScreen = returnScreen; identity = source.identity();
    }
    private CartographyDefinition book() { return source.document(); }
    private CartographyViewSource.WorldPosition worldPosition() { return source.worldPosition(); }
    private boolean showPlayerMarker() { return worldPosition() != null; }
    private UiRect pageBounds() { return layout.pages() == null ? new UiRect(layout.window().left() + 8, layout.window().top() + 30, layout.window().left() + 8, layout.window().bottom() - 30) : layout.pages(); }
    private UiRect connectionBounds() { var bounds = pageBounds(); return new UiRect(bounds.left(), (bounds.top() + bounds.bottom()) / 2, bounds.right(), bounds.bottom()); }
    private UiRect paperBounds() { return layout.paper(); }
    private UiRect viewport() { return layout.viewport(); }
    private MapPage page() { var book = book(); return book == null ? null : book.page(pageId); }
    private MapCanvasTransform transform() {
        return transforms.computeIfAbsent(pageId, id -> {
            var saved = source instanceof GameplaySource ? ClientLiveCartographyState.readingView(identity, id) : null;
            return saved == null ? fit() : restoreView(saved, page(), viewport());
        });
    }
    private MapCanvasTransform fit() {
        return fit(page(), viewport());
    }
    private static MapCanvasTransform fit(MapPage page, UiRect bounds) {
        return MapCanvasTransform.fit(page.width(), page.height(), bounds.left(), bounds.top(), bounds.width(), bounds.height());
    }
    private static ClientLiveCartographyState.ReadingView readingView(MapCanvasTransform transform, MapPage page, UiRect bounds) {
        var center = transform.toCanvas((bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0);
        return new ClientLiveCartographyState.ReadingView(center, transform.scale() / fit(page, bounds).scale());
    }
    private static MapCanvasTransform restoreView(ClientLiveCartographyState.ReadingView saved, MapPage page, UiRect bounds) {
        double x = (bounds.left() + bounds.right()) / 2.0;
        double y = (bounds.top() + bounds.bottom()) / 2.0;
        return fit(page, bounds).zoom(x, y, saved.relativeScale()).center(saved.center(), x, y);
    }
    private void setTransform(MapCanvasTransform transform) {
        transforms.put(pageId, transform);
        if (source instanceof GameplaySource && !followPlayer)
            ClientLiveCartographyState.readingView(identity, pageId, readingView(transform, page(), viewport()));
    }
    private List<LobbyDestinationView> availableDestinations() {
        return source instanceof GameplaySource ? ClientLobbyDestinationState.destinations() : List.of();
    }

    private Status availableTutorial() {
        return source instanceof GameplaySource ? ClientLobbyTutorialState.status() : Status.UNAVAILABLE;
    }

    @Override protected void init() {
        if (!source.available()) { onClose(); return; }
        if (pageId == null) {
            pageId = source.initialPageId();
            if (pageId == null || book().page(pageId) == null) pageId = book().basePageId();
            if (worldPosition() != null) locate(false);
        }
        boolean multiplePages = book().pages().size() > 1;
        showPages &= multiplePages;
        destinations = availableDestinations();
        selectedDestination = ClientLobbyDestinationState.selected();
        tutorialStatus = availableTutorial();
        boolean hasDestinations = !destinations.isEmpty() || tutorialStatus != Status.UNAVAILABLE;
        showDestinations &= hasDestinations;
        boolean showSidebar = showPages || showDestinations;
        layout = embedded ? CartographyViewerLayout.computeInBody(width, height, showSidebar)
            : CartographyViewerLayout.compute(width, height - 60, page().width(), page().height(), showSidebar);
        var nextViewport = viewport();
        if (previousViewport != null && !previousViewport.equals(nextViewport)) {
            transforms.replaceAll((id, saved) -> {
                var savedPage = book().page(id);
                return restoreView(readingView(saved, savedPage, previousViewport), savedPage, nextViewport);
            });
        }
        previousViewport = nextViewport;
        var window = layout.window();
        int footerWidth = multiplePages ? Math.min(56, (window.width() - 24) / 4) : 0;
        int locateWidth = Math.min(104, (window.width() - 24 - footerWidth) / (hasDestinations ? 3 : 2)), fitWidth = locateWidth;
        backButton = null;
        if (multiplePages) {
            backButton = button("screen.veiled.map.back", window.left() + 8, window.bottom() - 26, footerWidth,
                () -> { if (!history.isEmpty()) openPage(history.pop(), null, false); });
            backButton.active = !history.isEmpty();
        }
        button("screen.veiled.map.locate", window.left() + 8 + (multiplePages ? footerWidth + 4 : 0), window.bottom() - 26, locateWidth, () -> locate(true)).active = showPlayerMarker();
        button("screen.veiled.map.fit", window.right() - 8 - fitWidth, window.bottom() - 26, fitWidth, () -> setTransform(fit()));
        if (hasDestinations) {
            String label = destinations.isEmpty() ? "veiled.tutorial.title" : "screen.veiled.map.destinations";
            button(label, window.right() - 12 - fitWidth - locateWidth, window.bottom() - 26, locateWidth, () -> {
                showDestinations = !showDestinations;
                if (showDestinations) showPages = false;
                rebuildWidgets();
            });
        }
        if (multiplePages) button(embedded && showConnections ? "screen.veiled.map.connections" : "screen.veiled.map.pages",
            window.left() + 8, window.top() + 6, Math.max(40, Math.min(120, window.width() - 194)), () -> {
                if (embedded && showPages && !showConnections) showConnections = true;
                else { showPages = !showPages; showConnections = false; }
                if (showPages) showDestinations = false;
                rebuildWidgets();
            });
        button(showHotspots ? "screen.veiled.map.links_on" : "screen.veiled.map.links_off", window.left() + (multiplePages ? Math.min(132, window.width() - 172) : 8), window.top() + 6, 80,
            () -> { showHotspots = !showHotspots; rebuildWidgets(); });
        if (window.width() >= 430) button(followPlayer ? "screen.veiled.map.follow_on" : "screen.veiled.map.follow_off", window.right() - 88, window.top() + 6, 80,
            () -> { followPlayer = !followPlayer; if (followPlayer) locate(true); rebuildWidgets(); }).active = showPlayerMarker();
        if (source instanceof GameplaySource && ClientSpatialState.context() != null && ClientCartographyState.previewReady())
            button("screen.veiled.map.upcoming", window.right() - (window.width() >= 430 ? 172 : 88), window.top() + 6, 80,
                () -> minecraft.gui.setScreen(new CartographyPanel(new PreviewSource(), null, shell)));
        button("screen.veiled.map.zoom_out", paperBounds().right() - 52, window.top() + 34, 20, () -> zoom(1 / 1.25));
        button("screen.veiled.map.zoom_in", paperBounds().right() - 28, window.top() + 34, 20, () -> zoom(1.25));
        if (showPages) {
            var bounds = pageBounds(); var connections = embedded ? bounds : connectionBounds();
            var document = book();
            var pageListBounds = embedded ? bounds : new UiRect(bounds.left(), bounds.top(), bounds.right(), connections.top() - 4);
            if (!embedded || !showConnections) {
                if (validation == null) {
                    validationJobs = new CartographyEditorJobs(minecraft);
                    validation = new CartographyValidationCache(validationJobs, () -> rebuildPages = true);
                }
                var result = validation.update(identity, 0, document, () -> source.available() && book() == document);
                pages.build(pageListBounds, font, document, pageId, result,
                    widget -> addRenderableWidget(widget), id -> { openPage(id, null, true); rebuildWidgets(); }, () -> rebuildPages = true, null);
            }
            var links = connections(book(), pageId);
            int header = embedded ? 0 : 20;
            int visible = embedded && !showConnections ? 0 : Math.max(0, (connections.height() - header) / 22);
            connectionOffset = Math.clamp(connectionOffset, 0, Math.max(0, links.size() - visible));
            for (int i = connectionOffset; i < Math.min(links.size(), connectionOffset + visible); i++) {
                var link = links.get(i); var target = book().page(link.pageId());
                var label = Component.literal((link.outgoing() ? "> " : "< ") + link.label() + " / " + target.displayName());
                var button = addRenderableWidget(Button.builder(label, ignored -> openPage(link.pageId(), link.focus(), true))
                    .bounds(connections.left(), connections.top() + header + (i - connectionOffset) * 22, connections.width(), 20).build());
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(link.outgoing()
                    ? page().displayName() + " -> " + target.displayName() : target.displayName() + " -> " + page().displayName())));
            }
        }
        if (showDestinations) {
            var bounds = pageBounds();
            var tutorialActions = ClientLobbyTutorialState.availableActions(tutorialStatus);
            int header = tutorialStatus == Status.UNAVAILABLE ? 0 : 22;
            int visible = Math.max(0, (bounds.height() - header) / 22);
            int count = destinations.size() + tutorialActions.size();
            destinationOffset = Math.clamp(destinationOffset, 0, Math.max(0, count - visible));
            for (int i = destinationOffset; i < Math.min(count, destinationOffset + visible); i++) {
                int y = bounds.top() + header + (i - destinationOffset) * 22;
                if (i < tutorialActions.size()) {
                    var action = tutorialActions.get(i);
                    button("veiled.tutorial.action." + action.name().toLowerCase(Locale.ROOT), bounds.left(), y,
                        bounds.width(), () -> ClientLobbyTutorialState.request(action));
                    continue;
                }
                var destination = destinations.get(i - tutorialActions.size());
                var label = Component.translatable(destination.labelKey());
                var display = destination.id().equals(ClientLobbyDestinationState.selected()) ? Component.literal("> ").append(label) : label;
                addRenderableWidget(Button.builder(display, ignored -> ClientLobbyDestinationState.select(destination.id())).bounds(bounds.left(), y, bounds.width(), 20).build());
            }
        }
    }
    private Button button(String key, int x, int y, int w, Runnable action) {
        return addRenderableWidget(Button.builder(Component.translatable(key), ignored -> action.run()).bounds(x, y, w, 20).build());
    }
    private void zoom(double factor) {
        var bounds = viewport(); followPlayer = false;
        setTransform(transform().zoom((bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0, factor));
    }
    private void locate(boolean center) {
        var position = worldPosition(); var book = book();
        if (position == null || book == null) return;
        String resolved = MapPageResolver.resolveOnOpen(book, pageId, position.x(), position.y(), position.z());
        var target = book.page(resolved);
        var marker = MapPlayerMarker.of(target, position.x(), position.y(), position.z(), position.yaw());
        openPage(resolved, center ? marker.position() : null, false);
    }
    private void openPage(String id, MapPoint focus, boolean remember) {
        if (book().page(id) == null) return;
        if (remember && pageId != null && !pageId.equals(id)) history.push(pageId);
        if (remember) followPlayer = false;
        if (!id.equals(pageId)) rebuildPages = true;
        pageId = id; source.rememberPage(id);
        if (focus != null) {
            var bounds = viewport();
            setTransform(transform().center(focus, (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0));
        }
    }
    @Override public void tick() {
        if (!source.available()) { onClose(); return; }
        if (followPlayer) locate(true);
        if (!destinations.equals(availableDestinations()) || tutorialStatus != availableTutorial()
                || !java.util.Objects.equals(selectedDestination, ClientLobbyDestinationState.selected())) {
            if (tutorialStatus != availableTutorial()) destinationOffset = 0;
            rebuildPages = true;
        }
        if (backButton != null) backButton.active = !history.isEmpty();
        if (rebuildPages) {
            rebuildPages = false; rebuildWidgets();
            for (var child : children()) if (child instanceof net.minecraft.client.gui.components.EditBox box) { setFocused(box); break; }
        }
    }
    @Override public boolean mouseClicked(MouseButtonEvent event, boolean doubleClick) {
        if (layout != null && !layout.window().contains(event.x(), event.y())) { onClose(); return true; }
        if (getChildAt(event.x(), event.y()).isPresent()) return super.mouseClicked(event, doubleClick);
        if (page() != null && viewport().contains(event.x(), event.y())) {
            setFocused(null);
            if (event.button() == InputConstants.MOUSE_BUTTON_RIGHT && source.allowAnnotations()) {
                var point = transform().toCanvas(event.x(), event.y());
                if (!CartographyValidator.inside(page(), point)) return true;
                var selected = ClientMapAnnotations.page(pageId).stream().filter(note -> {
                    var screen = transform().toScreen(note.point()); return Math.hypot(screen.x() - event.x(), screen.y() - event.y()) <= 8;
                }).findFirst().orElse(null);
                if (selected == null && ClientMapAnnotations.full()) return true;
                String notePage = pageId; var noteId = selected == null ? UUID.randomUUID() : selected.id(); var notePoint = selected == null ? point : selected.point();
                minecraft.gui.setScreen(new MapAnnotationScreen(shell, selected == null ? "" : selected.text(), text -> ClientMapAnnotations.save(identity, noteId, notePage, notePoint, text)));
                return true;
            }
            if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE) { panning = true; followPlayer = false; return true; }
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                var point = transform().toCanvas(event.x(), event.y());
                var hotspot = CartographyValidator.inside(page(), point) ? MapPolygons.hit(page().hotspots(), point) : null;
                if (hotspot != null) {
                    switch (hotspot.action()) { case MapHotspotAction.OpenPage action -> openPage(action.pageId(), action.focus(), true); }
                    return true;
                }
                panning = true; followPlayer = false; return true;
            }
        }
        return false;
    }
    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning) { setTransform(transform().pan(dx, dy)); return true; }
        return super.mouseDragged(event, dx, dy);
    }
    @Override public boolean mouseReleased(MouseButtonEvent event) {
        if (panning) { panning = false; return true; }
        return super.mouseReleased(event);
    }
    @Override public boolean mouseScrolled(double x, double y, double horizontal, double vertical) {
        if (showDestinations && pageBounds().contains(x, y)) {
            destinationOffset = Math.max(0, destinationOffset - (int) vertical);
            rebuildWidgets();
            return true;
        }
        if (showPages && (embedded && showConnections ? pageBounds() : connectionBounds()).contains(x, y)
                && (!embedded || showConnections)) { connectionOffset = Math.max(0, connectionOffset - (int) vertical); rebuildWidgets(); return true; }
        if (showPages && pageBounds().contains(x, y)) { pages.scroll(vertical); rebuildWidgets(); return true; }
        if (page() != null && viewport().contains(x, y)) { followPlayer = false; setTransform(transform().zoom(x, y, Math.pow(1.15, vertical))); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        MapCanvasRenderer.beginFrame();
        var page = page(); if (page == null) { super.extractRenderState(graphics, mouseX, mouseY, delta); return; }
        net.methanium.veiled.client.onboarding.OnboardingExposure.mapVisible();
        var paintMask = paper.extract(graphics, paperBounds(), (identity + pageId).hashCode());
        var bounds = viewport(); graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        var hovered = bounds.contains(mouseX, mouseY) ? MapPolygons.hit(page.hotspots(), transform().toCanvas(mouseX, mouseY)) : null;
        var position = worldPosition();
        var marker = position == null ? null : MapPlayerMarker.of(page, position.x(), position.y(), position.z(), position.yaw());
        MapCanvasRenderer.render(graphics, page, transform(), new MapRenderOptions(showHotspots, false,
            hovered == null ? null : hovered.id(), null, List.of(), null, List.of(), 48, true, marker), bounds, paintMask);
        if (source.allowAnnotations()) {
            graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
            for (var note : ClientMapAnnotations.page(pageId)) {
                var notePosition = transform().toScreen(note.point());
                graphics.fill((int) notePosition.x() - 2, (int) notePosition.y() - 2, (int) notePosition.x() + 3, (int) notePosition.y() + 3, 0xFF9B3351);
                graphics.text(font, note.text(), (int) notePosition.x() + 5, (int) notePosition.y() - 3, 0xFF9B3351, false);
            }
            graphics.disableScissor();
        }
        graphics.disableScissor();
        super.extractRenderState(graphics, mouseX, mouseY, delta);
        if (showPages && (!embedded || !showConnections)) pages.extract(graphics, font);
        if (showDestinations && tutorialStatus != Status.UNAVAILABLE) {
            var sidebar = pageBounds();
            var status = Component.translatable("veiled.tutorial.status." + tutorialStatus.name().toLowerCase(Locale.ROOT));
            graphics.text(font, font.plainSubstrByWidth(status.getString(), sidebar.width()),
                sidebar.left(), sidebar.top() + 6, 0xFFDCCDA7, false);
        }
        String zoom = Math.round(transform().scale() * 100) + "%";
        int zoomX = paperBounds().right() - 58 - font.width(zoom);
        graphics.text(font, zoom, zoomX, layout.window().top() + 38, 0xFF4C3627, false);
        int textLeft = embedded && showPages ? viewport().left() + 4 : paperBounds().left() + 12;
        graphics.text(font, font.plainSubstrByWidth(page.displayName(), Math.max(1, zoomX - textLeft - 6)), textLeft, layout.window().top() + 38, 0xFF4C3627, false);
        String breadcrumb = "";
        if (!history.isEmpty()) {
            var path = new ArrayList<String>();
            for (var id : history) { var previous = book().page(id); if (previous != null) path.addFirst(previous.displayName()); }
            path.add(page.displayName());
            breadcrumb = String.join(" > ", path);
        }
        boolean outside = marker != null && marker.presence() == MapPlayerMarker.Presence.OUTSIDE;
        if (outside) breadcrumb = Component.translatable("screen.veiled.map.projected_outside").getString() + (breadcrumb.isEmpty() ? "" : " | " + breadcrumb);
        if (!breadcrumb.isEmpty()) graphics.text(font, font.plainSubstrByWidth(breadcrumb, Math.max(1, paperBounds().right() - textLeft - 12)), textLeft, layout.window().top() + 52, outside ? 0xFFB35424 : 0xFF4C3627, false);
        if (showPages && !embedded) graphics.text(font, font.plainSubstrByWidth(Component.translatable("screen.veiled.map.connections").getString(), connectionBounds().width()),
            connectionBounds().left(), connectionBounds().top() + 4, 0xFFDCCDA7, false);
        if (bounds.contains(mouseX, mouseY)) {
            var hotspot = MapPolygons.hit(page.hotspots(), transform().toCanvas(mouseX, mouseY));
            if (hotspot != null) {
                var action = (MapHotspotAction.OpenPage) hotspot.action();
                var target = book().page(action.pageId());
                graphics.setTooltipForNextFrame(font, Component.literal(hotspot.label() + " > " + (target == null ? "?" : target.displayName())), mouseX, mouseY);
            } else if (marker != null) {
                var markerPoint = MapCanvasRenderer.markerPosition(page, transform(), marker);
                if (Math.hypot(markerPoint.x() - mouseX, markerPoint.y() - mouseY) <= 8)
                    graphics.setTooltipForNextFrame(font, Component.translatable(switch (marker.presence()) {
                        case INSIDE -> "screen.veiled.map.marker_inside";
                        case OUTSIDE -> "screen.veiled.map.marker_other_level";
                        case UNCONFIGURED -> "screen.veiled.map.marker_unconfigured";
                    }), mouseX, mouseY);
            }
        }
    }
    @Override public void onClose() { if (shell != this) shell.onClose(); else minecraft.gui.setScreen(returnScreen); }
    @Override public void removed() {
        if (validationJobs != null) {
            validationJobs.close();
            validationJobs = null;
            validation = null;
        }
        super.removed();
    }
    @Override public void extractBackground(GuiGraphicsExtractor g, int x, int y, float delta) {}
    @Override public boolean isPauseScreen() { return false; }

    private static final class GameplaySource implements CartographyViewSource {
        private final String identity = ClientCartographyState.identity();
        @Override public CartographyDefinition document() { return ClientCartographyState.book(); }
        @Override public String initialPageId() { return ClientCartographyState.lastPage(); }
        @Override public String identity() { return identity; }
        @Override public WorldPosition worldPosition() {
            var client = net.minecraft.client.Minecraft.getInstance();
            if (ClientCartographyState.preview() || client.player == null) return null;
            var player = client.player;
            return new WorldPosition(player.getX(), player.getY(), player.getZ(), player.getYRot());
        }
        @Override public boolean allowAnnotations() { return !ClientCartographyState.preview(); }
        @Override public boolean available() {
            var client = net.minecraft.client.Minecraft.getInstance();
            return identity.equals(ClientCartographyState.identity()) && client.player != null && client.level != null
                && ClientCartographyState.viewable(client.level.dimension().identifier().toString());
        }
        @Override public void rememberPage(String pageId) { ClientCartographyState.lastPage(pageId); }
    }

    private static final class PreviewSource implements CartographyViewSource {
        private final String identity = ClientCartographyState.previewIdentity();
        private String pageId;
        @Override public CartographyDefinition document() { return ClientCartographyState.previewBook(); }
        @Override public String initialPageId() { return pageId; }
        @Override public String identity() { return identity; }
        @Override public WorldPosition worldPosition() { return null; }
        @Override public boolean allowAnnotations() { return false; }
        @Override public boolean available() { return ClientCartographyState.previewReady() && identity.equals(ClientCartographyState.previewIdentity()); }
        @Override public void rememberPage(String pageId) { this.pageId = pageId; }
    }

    private static final class SnapshotSource implements CartographyViewSource {
        private final CartographyDefinition document;
        private final WorldPosition position;
        private final String identity = UUID.randomUUID().toString();
        private String pageId;

        private SnapshotSource(CartographyDefinition document, String initialPageId, WorldPosition position) {
            this.document = Objects.requireNonNull(document);
            this.pageId = initialPageId;
            this.position = position;
        }
        @Override public CartographyDefinition document() { return document; }
        @Override public String initialPageId() { return pageId; }
        @Override public String identity() { return identity; }
        @Override public WorldPosition worldPosition() { return position; }
        @Override public boolean allowAnnotations() { return false; }
        @Override public boolean available() { return true; }
        @Override public void rememberPage(String pageId) { this.pageId = pageId; }
    }
}
