package net.methanium.veiled.client.editor.cartography;

import java.util.UUID;
import java.util.Set;
import java.util.function.Function;
import net.methanium.veiled.client.editor.ClientMapEditorState;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.viewer.CartographyViewSource;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Result;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Status;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.Metadata;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.Location;
import net.methanium.veiled.client.screen.cartography.viewer.MapViewerScreen;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.network.view.cartography.MapEditorView;
import net.minecraft.client.gui.screens.Screen;

public final class EditorCartographyPreview implements CartographyViewSource {
    private final UUID session;
    private final long revision;
    private final CartographyDefinition original;
    private final WorldPosition position;
    private final MapViewerScreen screen;
    private String page;
    private ClientEditorRaster.Demand demand;
    private long generation;
    private Metadata metadata;

    public EditorCartographyPreview(MapEditorView view, CartographyDefinition original, String page, WorldPosition position, Screen back) {
        session = view.sessionId();
        revision = view.cartography().revision();
        this.original = original;
        this.page = page;
        this.position = position;
        screen = new MapViewerScreen(this, back);
    }

    public MapViewerScreen screen() { return screen; }
    public ClientEditorRaster.Demand demand() { return demand; }

    @Override public CartographyDefinition document() { return available() ? ClientMapEditorState.cartography() : original; }
    @Override public String initialPageId() { return page; }
    @Override public String identity() { return session + "/" + revision; }
    @Override public WorldPosition worldPosition() { return position; }
    @Override
    public Location location(String page, WorldPosition position) {
        var location = ClientMapEditorState.cartographyPresence(page, position.x(), position.y(), position.z());
        return location == null ? null : new Location(location.resolvedPage(), location.presence());
    }

    @Override public boolean allowAnnotations() { return false; }
    @Override public void rememberPage(String id) { page = id; }
    @Override public MapPage projectedPage(MapPage page) { return ClientMapEditorState.cartographyOverlayPage(page); }
    @Override public boolean pagedConnections() { return true; }

    @Override public CartographyPages.ConnectionWindow connections(String page, int offset, int limit) {
        return ClientMapEditorState.cartographyConnections(page, offset, limit);
    }

    @Override public int outgoingConnections(MapPage page) { return ClientMapEditorState.cartographyOutgoingLinks(page.id()); }

    @Override public Result diagnostics() {
        var current = ClientMapEditorState.cartographyMetadata();
        return current == null ? new Result(Status.PENDING, Set.of()) : new Result(Status.READY, current.invalidPages());
    }

    @Override public boolean changed() {
        long currentGeneration = ClientMapEditorState.cartographyLinkGeneration();
        var currentMetadata = ClientMapEditorState.cartographyMetadata();
        if (currentGeneration == generation && currentMetadata == metadata) return false;
        generation = currentGeneration;
        metadata = currentMetadata;
        return true;
    }

    @Override public void closeRaster() { ClientMapEditorState.closeCartographyPreview(this); }

    @Override
    public boolean available() {
        var view = ClientMapEditorState.view();
        return view != null && view.sessionId().equals(session) && view.cartography().revision() == revision
            && ClientMapEditorState.cartographyReady();
    }

    @Override
    public Function<RasterPageAddress, PixelTile> raster(MapPage visible, MapCanvasTransform transform, UiRect bounds) {
        if (!available()) return null;
        String id = visible.id();
        demand = new ClientEditorRaster.Demand(id, visible.width(), visible.height(), transform, bounds);
        return tile -> ClientMapEditorState.cartographyTile(id, tile);
    }
}
