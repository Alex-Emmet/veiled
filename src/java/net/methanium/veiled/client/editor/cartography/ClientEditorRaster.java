package net.methanium.veiled.client.editor.cartography;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.function.IntConsumer;
import net.methanium.veiled.client.screen.cartography.render.MapCanvasTransform;
import net.methanium.veiled.client.screen.cartography.render.MapRasterPages;
import net.methanium.veiled.client.screen.widgets.UiRect;
import net.methanium.veiled.map.cartography.model.MapPoint;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.RasterPageAddress;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol;

public final class ClientEditorRaster {
    private static final int MAX_ENTRIES = 4096;
    private static final long MAX_BYTES = 16L * 1024 * 1024;

    public record Demand(String page, int width, int height, MapCanvasTransform transform, UiRect bounds) {
        public MapRasterPages.Window window() {
            var top = transform.toCanvas(bounds.left(), bounds.top());
            var bottom = transform.toCanvas(bounds.right(), bounds.bottom());
            return MapRasterPages.window(new MapPoint(Math.max(0, top.x()), Math.max(0, top.y())),
                new MapPoint(Math.min(width, bottom.x()), Math.min(height, bottom.y())), transform.scale());
        }
    }

    record Query(String page, List<RasterPageAddress> positions) {}

    private record Key(String page, RasterPageAddress position) {}
    private record Tile(PixelTile pixels) {
        long bytes() { return 128L + (pixels == null ? 0 : pixels.encodedBytes()); }
    }
    private record Sample(Key key, int x, int y, IntConsumer completed) {}

    private final LinkedHashMap<Key, Tile> tiles = new LinkedHashMap<>(32, 0.75f, true);
    private long bytes;
    private String page;
    private MapRasterPages.Window window;
    private List<RasterPageAddress> visible = List.of();
    private int next;
    private Sample sample;

    void clear() {
        clearDemand();
        tiles.clear();
        bytes = 0;
    }

    void clearDemand() {
        page = null;
        window = null;
        visible = List.of();
        next = 0;
        sample = null;
    }

    boolean update(Demand demand) {
        if (demand == null) {
            if (window == null) return false;
            clearDemand();
            return true;
        }
        var wanted = demand.window();
        if (Objects.equals(page, demand.page()) && wanted.equals(window)) return false;
        if (sample != null && !sample.key().page().equals(demand.page())) sample = null;
        page = demand.page();
        window = wanted;
        visible = wanted.positions();
        next = 0;
        advance();
        return true;
    }

    boolean sample(String pageId, int x, int y, IntConsumer completed) {
        var key = new Key(pageId, new RasterPageAddress(x / PixelTile.SIZE, y / PixelTile.SIZE, 0));
        var select = new Sample(key, x, y, completed);
        var value = tiles.get(key);
        if (value != null) {
            complete(select, value.pixels());
            return false;
        }
        sample = select;
        return true;
    }

    boolean isSample(String page, List<RasterPageAddress> positions) {
        return sample != null && sample.key().page().equals(page) && positions.contains(sample.key().position());
    }

    void cancelSample() { sample = null; }

    Query query() {
        if (sample != null) return new Query(sample.key().page(), List.of(sample.key().position()));
        if (page == null) return null;

        var positions = new ArrayList<RasterPageAddress>(LiveMapPagesProtocol.MAX_TILES);
        for (int i = next; i < visible.size() && positions.size() < LiveMapPagesProtocol.MAX_TILES; i++) {
            var position = visible.get(i);
            if (!tiles.containsKey(new Key(page, position))) positions.add(position);
            if (!positions.isEmpty() && position.detail() >= 4) break;
        }
        return positions.isEmpty() ? null : new Query(page, positions);
    }

    void receive(String pageId, List<RasterPageAddress> positions, List<PixelTile> pixels) {
        for (int i = 0; i < positions.size(); i++) {
            var key = new Key(pageId, positions.get(i));
            var tile = new Tile(pixels.get(i));
            var old = tiles.put(key, tile);
            bytes += tile.bytes() - (old == null ? 0 : old.bytes());
            while (bytes > MAX_BYTES || tiles.size() > MAX_ENTRIES) bytes -= tiles.pollFirstEntry().getValue().bytes();

            if (sample != null && sample.key().equals(key)) {
                var selected = sample;
                sample = null;
                complete(selected, tile.pixels());
            }
        }

        if (Objects.equals(page, pageId)) advance();
    }

    boolean loading() { return window == null || next < visible.size(); }

    private void advance() {
        while (next < visible.size() && tiles.containsKey(new Key(page, visible.get(next)))) next++;
    }

    public PixelTile tile(String pageId, RasterPageAddress position) {
        var value = tiles.get(new Key(pageId, position));
        return value == null ? null : value.pixels();
    }

    private static void complete(Sample sample, PixelTile tile) {
        int pixel = tile == null ? 0 : tile.decode()[sample.y() % PixelTile.SIZE * PixelTile.SIZE + sample.x() % PixelTile.SIZE];
        sample.completed().accept(pixel);
    }
}
