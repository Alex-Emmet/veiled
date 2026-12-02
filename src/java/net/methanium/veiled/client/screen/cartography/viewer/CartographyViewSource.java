package net.methanium.veiled.client.screen.cartography.viewer;

import net.methanium.veiled.map.cartography.model.*;

import net.methanium.veiled.client.screen.*;

import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.client.cartography.ClientLiveMapViewport;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.Location;

import java.util.function.Function;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;

public interface CartographyViewSource {
    record WorldPosition(double x, double y, double z, float yaw) {}

    CartographyDefinition document();
    String initialPageId();
    String identity();
    WorldPosition worldPosition();
    boolean allowAnnotations();
    boolean available();
    void rememberPage(String pageId);
    default Function<RasterPageAddress, PixelTile> raster(MapPage page, MapCanvasTransform transform, UiRect bounds) { return null; }
    default MapPage projectedPage(MapPage page) { return page; }
    default boolean pagedConnections() { return false; }
    default CartographyPages.ConnectionWindow connections(String page, int offset, int limit) { return null; }
    default int outgoingConnections(MapPage page) { return page.hotspots().size(); }
    default net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Result diagnostics() { return null; }
    default boolean changed() { return false; }
    default void closeRaster() {}
    default Location location(String page, WorldPosition position) {
        var book = document();
        return new Location(MapPageResolver.resolveOnOpen(book, page, position.x(), position.y(), position.z()),
            book.indexedPages().presence(page, position.x(), position.y(), position.z()));
    }
    default ClientLiveMapViewport openViewport(Runnable changed) { return null; }
    default void closeViewport(ClientLiveMapViewport viewport) { viewport.close(); }
}
