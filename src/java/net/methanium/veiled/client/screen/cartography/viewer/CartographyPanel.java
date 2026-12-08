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
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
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
    private final Map<String, MapCanvasTransform> transforms = new LinkedHashMap<>(16, 0.75f, true) {
        @Override protected boolean removeEldestEntry(Map.Entry<String, MapCanvasTransform> eldest) {
            return size() > 96;
        }
    };
    private final Deque<String> history = new ArrayDeque<>();
    private final CartographyViewSource source;
    private final String identity;
    private final Screen returnScreen;
    private final Screen shell;
    private String pageId;
    private boolean panning, followPlayer;
    private UiRect previousViewport;
    private Button backButton;
    private final CartographyPageList pages = new CartographyPageList(this::pageHeaders);
    private CartographyEditorJobs sidebarJobs;
    private CartographyValidationCache validation;
    private boolean showPages, showHotspots, rebuildPages;
    private CartographyViewerLayout layout;
    private int connectionOffset;
    private ConnectionRequest connectionRequest;
    private CartographyPages.ConnectionWindow connectionWindow;
    private List<LobbyDestinationView> destinations = List.of();
    private String selectedDestination;
    private Status tutorialStatus = Status.UNAVAILABLE;
    private boolean showDestinations;
    private int destinationOffset;
    private boolean embedded;
    private boolean showConnections;
    private ClientLiveMapViewport liveViewport;
    private PendingPage pendingPage;
    private boolean waitingToLocate;
    private boolean centerAfterLocate;
    private record PendingPage(String id, MapPoint focus, boolean remember, boolean locate) {}
    public void initInBody(int width, int bodyHeight) {
        embedded = true;
        init(width, bodyHeight);
    }
    private record ConnectionRequest(CartographyDefinition document, String pageId, int offset, int limit) {
        boolean matches(ConnectionRequest other) {
            return other != null && document == other.document && pageId.equals(other.pageId)
                && offset == other.offset && limit == other.limit;
        }
    }

    private CartographyPages.ConnectionWindow connections(CartographyDefinition document, int limit) {
        var request = new ConnectionRequest(document, pageId, connectionOffset, limit);
        if (request.matches(connectionRequest)) return connectionWindow;

        connectionRequest = request;
        connectionWindow = null;
        sidebarJobs.submit("connections", () -> document.indexedPages().connections(request.pageId(), request.offset(), request.limit()), (window, failure) -> {
            if (connectionRequest != request) return;
            if (!source.available() || document != book() || !request.pageId().equals(pageId)) {
                connectionRequest = null;
                return;
            }
            if (failure != null) {
                connectionRequest = null;
                System.getLogger(CartographyPanel.class.getName()).log(System.Logger.Level.WARNING, "Unable to read map connections", failure);
                return;
            }

            connectionOffset = window.offset();
            connectionRequest = new ConnectionRequest(document, request.pageId(), window.offset(), limit);
            connectionWindow = window;
            rebuildPages = true;
        });
        return connectionWindow;
    }

    public CartographyPanel(Screen shell) { this(new GameplaySource(), shell, null); }
    public static CartographyPanel catalogue(CartographyDefinition document, String previewDigest, Screen returnScreen) {
        return catalogue(document, previewDigest, returnScreen, false, () -> {});
    }

    public static CartographyPanel catalogue(CartographyDefinition document, String previewDigest, Screen returnScreen,
            boolean paged, Runnable release) {
        net.methanium.veiled.hosting.catalogue.archive.PackagePaths.requireHash(previewDigest);
        return new CartographyPanel(new CatalogueSource(Objects.requireNonNull(document), previewDigest, paged, release), null, returnScreen);
    }

    private record CatalogueSource(CartographyDefinition document, String identity, boolean paged, Runnable release)
            implements CartographyViewSource {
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
    private boolean pagedCatalogue() { return source instanceof CatalogueSource catalogue && catalogue.paged(); }
    private CartographyViewSource.WorldPosition worldPosition() { return source.worldPosition(); }
    private boolean showPlayerMarker() { return worldPosition() != null; }
    private UiRect pageBounds() { return layout.pages() == null ? new UiRect(layout.window().left() + 8, layout.window().top() + 30, layout.window().left() + 8, layout.window().bottom() - 30) : layout.pages(); }
    private UiRect connectionBounds() { var bounds = pageBounds(); return new UiRect(bounds.left(), (bounds.top() + bounds.bottom()) / 2, bounds.right(), bounds.bottom()); }
    private UiRect paperBounds() { return layout.paper(); }
    private UiRect viewport() { return layout.viewport(); }
    private MapPage page() { return page(pageId); }

    private MapPage page(String id) {
        var book = book();
        return id == null || book == null ? null : liveViewport == null ? book.page(id) : liveViewport.header(id);
    }

    private HeaderWindow pageHeaders(String search, int offset, int rows) {
        return liveViewport == null ? null : liveViewport.pageHeaders(search, offset, rows);
    }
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
        if (liveViewport == null) liveViewport = source.openViewport(() -> rebuildPages = true);
        if (pageId == null) {
            var initial = source.initialPageId();
            pageId = page(initial) == null ? book().basePageId() : initial;
            if (liveViewport != null) liveViewport.select(pageId);
            if (liveViewport != null && initial != null && !initial.equals(pageId)) {
                pendingPage = new PendingPage(initial, null, false, worldPosition() != null);
                liveViewport.requestHeader(initial);
            } else if (worldPosition() != null) locate(false);
        }
        boolean multiplePages = (liveViewport == null ? book().pages().size() : liveViewport.pageCount()) > 1;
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
            transforms.keySet().removeIf(id -> page(id) == null);
            transforms.replaceAll((id, saved) -> {
                var savedPage = page(id);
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
            if (liveViewport == null && !source.pagedConnections() && sidebarJobs == null) sidebarJobs = new CartographyEditorJobs(minecraft);
            int header = embedded ? 0 : 20;
            int visible = embedded && !showConnections ? 0 : Math.max(0, (connections.height() - header) / 22);
            var links = visible == 0 ? null : connectionWindow(document, visible);
            if (links != null) connectionOffset = links.offset();
            var pageListBounds = embedded ? bounds : new UiRect(bounds.left(), bounds.top(), bounds.right(), connections.top() - 4);
            if (!embedded || !showConnections) {
                if (liveViewport == null && !source.pagedConnections() && validation == null && !pagedCatalogue()) {
                    validation = new CartographyValidationCache(sidebarJobs, () -> rebuildPages = true);
                }
                var result = liveViewport != null ? null : pagedCatalogue() ? new CartographyValidationCache.Result(CartographyValidationCache.Status.READY, Set.of())
                    : source.pagedConnections() ? source.diagnostics()
                    : validation.update(identity, 0, document, () -> source.available() && book() == document);
                pages.build(pageListBounds, font, document, pageId,
                    liveViewport == null ? ignored -> result : liveViewport::diagnostics,
                    widget -> addRenderableWidget(widget), id -> { openPage(id, null, true); rebuildWidgets(); }, () -> rebuildPages = true, null,
                    liveViewport == null ? source::outgoingConnections : liveViewport::outgoingConnections);
            }
            for (int i = 0; links != null && i < links.rows().size(); i++) {
                var link = links.rows().get(i); var target = page(link.pageId());
                var targetName = target == null ? link.pageId() : target.displayName();
                var label = Component.literal((link.outgoing() ? "> " : "< ") + link.label() + " / " + targetName);
                var button = addRenderableWidget(Button.builder(label, ignored -> openPage(link.pageId(), link.focus(), true))
                    .bounds(connections.left(), connections.top() + header + i * 22, connections.width(), 20).build());
                button.setTooltip(net.minecraft.client.gui.components.Tooltip.create(Component.literal(link.outgoing()
                    ? page().displayName() + " -> " + targetName : targetName + " -> " + page().displayName())));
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
        waitingToLocate = false;
        setTransform(transform().zoom((bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0, factor));
    }
    private void locate(boolean center) {
        var position = worldPosition();
        if (position == null || book() == null) return;
        var location = location(pageId, position);
        waitingToLocate = location == null;
        if (waitingToLocate) {
            centerAfterLocate = center;
            return;
        }
        String resolved = location.selectedPage();
        var target = page(resolved);
        if (target == null) {
            if (liveViewport != null && !liveViewport.missingHeader(resolved)) {
                liveViewport.requestHeader(resolved);
                waitingToLocate = true;
                centerAfterLocate = center;
            }
            return;
        }
        var marker = MapPlayerMarker.of(target, position.x(), position.z(), position.yaw(), MapPlayerMarker.Presence.UNCONFIGURED);
        openPage(resolved, center ? marker.position() : null, false);
    }
    private void openPage(String id, MapPoint focus, boolean remember) {
        if (remember) followPlayer = false;
        if (remember) waitingToLocate = false;
        if (page(id) == null) {
            if (liveViewport != null && !liveViewport.missingHeader(id)) {
                pendingPage = new PendingPage(id, focus, remember, false);
                liveViewport.requestHeader(id);
            }
            return;
        }
        pendingPage = null;
        if (remember && pageId != null && !pageId.equals(id)) history.push(pageId);
        if (!id.equals(pageId)) rebuildPages = true;
        pageId = id; source.rememberPage(id);
        if (liveViewport != null) liveViewport.select(id);
        if (focus != null) {
            var bounds = viewport();
            setTransform(transform().center(focus, (bounds.left() + bounds.right()) / 2.0, (bounds.top() + bounds.bottom()) / 2.0));
        }
    }
    private CartographyPages.ConnectionWindow connectionWindow(CartographyDefinition document, int visible) {
        if (liveViewport != null) return liveViewport.connections(pageId, connectionOffset, visible);
        if (source.pagedConnections()) return source.connections(pageId, connectionOffset, visible);
        return connections(document, visible);
    }

    @Override public void tick() {
        if (!source.available()) { onClose(); return; }
        if (pendingPage != null) {
            var next = pendingPage;
            if (page(next.id()) != null || liveViewport.missingHeader(next.id())) {
                pendingPage = null;
                if (page(next.id()) != null) openPage(next.id(), next.focus(), next.remember());
                if (next.locate()) locate(false);
            }
        }
        if (pendingPage == null) {
            if (followPlayer) locate(true);
            else if (waitingToLocate) locate(centerAfterLocate);
        }
        if (liveViewport != null) liveViewport.tick();
        if (source.changed()) rebuildPages = true;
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
            if (event.button() == InputConstants.MOUSE_BUTTON_MIDDLE) { panning = true; followPlayer = false; waitingToLocate = false; return true; }
            if (event.button() == InputConstants.MOUSE_BUTTON_LEFT) {
                var point = transform().toCanvas(event.x(), event.y());
                if (CartographyValidator.inside(page(), point)) {
                    if (liveViewport != null) {
                        if (liveViewport.activateHotspot(point, this::openHotspot)) return true;
                    } else {
                        var hotspot = MapCanvasRenderer.hitHotspot(source.projectedPage(page()), point, !pagedCatalogue());
                        if (hotspot != null) {
                            openHotspot(hotspot);
                            return true;
                        }
                    }
                }
                panning = true; followPlayer = false; waitingToLocate = false; return true;
            }
        }
        return false;
    }

    private void openHotspot(MapHotspot hotspot) {
        panning = false;
        var action = (MapHotspotAction.OpenPage) hotspot.action();
        openPage(action.pageId(), action.focus(), true);
    }

    @Override public boolean mouseDragged(MouseButtonEvent event, double dx, double dy) {
        if (panning) {
            if (liveViewport != null) liveViewport.cancelHotspotActivation();
            setTransform(transform().pan(dx, dy));
            return true;
        }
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
        if (page() != null && viewport().contains(x, y)) { followPlayer = false; waitingToLocate = false; setTransform(transform().zoom(x, y, Math.pow(1.15, vertical))); return true; }
        return super.mouseScrolled(x, y, horizontal, vertical);
    }
    @Override public void extractRenderState(GuiGraphicsExtractor graphics, int mouseX, int mouseY, float delta) {
        MapCanvasRenderer.beginFrame();
        var page = page(); if (page == null) { super.extractRenderState(graphics, mouseX, mouseY, delta); return; }
        var bounds = viewport();
        if (liveViewport != null) {
            liveViewport.update(page, transform(), bounds);
            page = liveViewport.projected(page);
        } else page = source.projectedPage(page);
        net.methanium.veiled.client.onboarding.OnboardingExposure.mapVisible();
        var paintMask = paper.extract(graphics, paperBounds(), (identity + pageId).hashCode());
        graphics.enableScissor(bounds.left(), bounds.top(), bounds.right(), bounds.bottom());
        MapHotspot hovered = null;
        if (bounds.contains(mouseX, mouseY)) {
            var point = transform().toCanvas(mouseX, mouseY);
            if (CartographyValidator.inside(page, point)) hovered = liveViewport == null
                ? MapCanvasRenderer.hitHotspot(page, point, false) : liveViewport.hoverHotspot(point);
        }
        var position = worldPosition(); var marker = position == null ? null : playerMarker(page, position);
        MapCanvasRenderer.render(graphics, page, transform(), new MapRenderOptions(showHotspots, false,
            hovered == null || liveViewport != null ? null : hovered.id(), null, List.of(), null, List.of(), 48, true, marker,
            liveViewport == null ? null : hovered), bounds, paintMask,
            liveViewport == null ? source.raster(page, transform(), bounds) : liveViewport::tile,
            liveViewport == null ? null : liveViewport.hotspotOutlines());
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
            for (var id : history) { var previous = page(id); if (previous != null) path.addFirst(previous.displayName()); }
            path.add(page.displayName());
            breadcrumb = String.join(" > ", path);
        }
        boolean outside = marker != null && marker.presence() == MapPlayerMarker.Presence.OUTSIDE;
        if (outside) breadcrumb = Component.translatable("screen.veiled.map.projected_outside").getString() + (breadcrumb.isEmpty() ? "" : " | " + breadcrumb);
        if (!breadcrumb.isEmpty()) graphics.text(font, font.plainSubstrByWidth(breadcrumb, Math.max(1, paperBounds().right() - textLeft - 12)), textLeft, layout.window().top() + 52, outside ? 0xFFB35424 : 0xFF4C3627, false);
        if (showPages && !embedded) graphics.text(font, font.plainSubstrByWidth(Component.translatable("screen.veiled.map.connections").getString(), connectionBounds().width()),
            connectionBounds().left(), connectionBounds().top() + 4, 0xFFDCCDA7, false);
        if (bounds.contains(mouseX, mouseY)) {
            if (hovered != null) {
                var action = (MapHotspotAction.OpenPage) hovered.action();
                var target = page(action.pageId());
                graphics.setTooltipForNextFrame(font, Component.literal(hovered.label() + " > " + (target == null ? "?" : target.displayName())), mouseX, mouseY);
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

    private MapPlayerMarker playerMarker(MapPage page, CartographyViewSource.WorldPosition position) {
        var location = location(page.id(), position);
        return location == null ? null : MapPlayerMarker.of(page, position.x(), position.z(), position.yaw(), location.currentPagePresence());
    }

    private net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.Location location(String page,
            CartographyViewSource.WorldPosition position) {
        return liveViewport == null ? source.location(page, position) : liveViewport.location(page);
    }

    @Override public void onClose() { if (shell != this) shell.onClose(); else minecraft.gui.setScreen(returnScreen); }
    @Override public void removed() {
        source.closeRaster();
        if (liveViewport != null) {
            source.closeViewport(liveViewport);
            liveViewport = null;
            pendingPage = null;
        }
        if (sidebarJobs != null) {
            sidebarJobs.close();
            sidebarJobs = null;
            validation = null;
            connectionRequest = null;
            connectionWindow = null;
        }
        if (source instanceof CatalogueSource catalogue) {
            if (catalogue.paged()) MapCanvasRenderer.releaseDocument(catalogue.document());
            catalogue.release().run();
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
        @Override public ClientLiveMapViewport openViewport(Runnable changed) {
            return ClientLiveCartographyState.openViewport(changed);
        }
        @Override public void closeViewport(ClientLiveMapViewport viewport) {
            ClientLiveCartographyState.closeViewport(viewport);
        }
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
        @Override public ClientLiveMapViewport openViewport(Runnable changed) {
            return ClientCartographyState.openPreviewViewport(changed);
        }
        @Override public void closeViewport(ClientLiveMapViewport viewport) {
            ClientCartographyState.closePreviewViewport(viewport);
        }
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
