package net.methanium.veiled.infrastructure.persistence.cartography;

import static net.methanium.veiled.infrastructure.persistence.cartography.DraftCartographyCodec.*;
import static net.methanium.veiled.infrastructure.persistence.cartography.DraftCartographyIndex.*;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.sql.Connection;
import java.sql.SQLException;
import java.util.AbstractList;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.TreeMap;
import java.util.UUID;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.CartographyDefinition;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.CartographyPageSection;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.TileAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.codec.cartography.CartographyFrameStore;

final class DraftCartographyBlocks {
    record Page(String id, String index, int layout) {
        Page {
            if (!CartographyValidator.validId(id) || !validDigest(index) || layout != HISTORICAL && layout != SPARSE) throw new IllegalArgumentException("Invalid cartography page index");
        }
    }

    private record Source(Block block, DraftCartographySpool.Slice slice, Header header) {}
    private record PageData(Page page, List<Source> sources) {}
    private record RasterSummary(int mask, int bytes) {}

    private DraftCartographyBlocks() {}

    record Opened(List<MapPage> pages, Runnable close) {}

    static Opened open(Connection connection, UUID map, List<Page> pages) throws SQLException, IOException {
        var store = new CartographyFrameStore();
        var spool = new DraftCartographySpool(store);
        try {
            var sources = new ArrayList<PageData>(pages.size());
            var ordinals = new HashMap<String, Integer>();
            long[] weights = new long[pages.size() + 1];
            for (var page : pages) {
                var blocks = DraftCartographyIndex.open(connection, map, page.id(), page.layout(), loaded -> {
                    var block = loaded.block();
                    var slice = spool.slice(loaded.payload());
                    return new Source(block, slice, block.kind() == HEADER ? header(loaded.payload()) : null);
                });
                if (blocks.isEmpty() || !page.index().equals(digest(blocks.stream().map(Source::block).toList(), page.layout()))) {
                    throw new IOException("Cartography page index does not match the draft root");
                }
                var header = blocks.getFirst().header();
                int ordinal = sources.size();
                if (header == null || !page.id().equals(header.id()) || ordinals.put(page.id(), ordinal) != null)
                    throw new IOException("Invalid cartography page header " + page.id());

                long bytes = 1024;
                for (var block : blocks) {
                    bytes = Math.addExact(bytes, block.block().bytes() + 512L * block.block().count());
                }
                weights[ordinal + 1] = Math.addExact(weights[ordinal], bytes);
                sources.add(new PageData(page, blocks));
            }
            var directory = new CartographyPageSection.PageSource() {
                @Override public MapPage page(int ordinal) {
                    var entry = sources.get(ordinal);
                    long offset = entry.sources().getFirst().slice().offset();
                    return store.cached(offset, 1024, () -> {
                        try { return List.of(decodePage(entry, spool)); }
                        catch (IOException failure) { throw new UncheckedIOException(failure); }
                    }).getFirst();
                }

                @Override public long admissionBytes(int first, int count) {
                    return weights[first + count] - weights[first];
                }
            };
            var indexed = CartographyPages.indexed(sources.size(), directory, id -> ordinals.getOrDefault(id, -1));
            return new Opened(indexed, store::close);
        } catch (SQLException | IOException | RuntimeException | Error failure) {
            net.methanium.veiled.server.lifecycle.DetachedStorageDrain.releaseAfterRetrying(
                "unopened draft cartography " + map, java.util.concurrent.CompletableFuture.completedFuture(null), store);
            throw failure;
        }
    }

    private static MapPage decodePage(PageData entry, DraftCartographySpool spool) throws IOException {
        var blocks = entry.sources();
        var header = blocks.getFirst().header();
        var raster = new RasterTiles(blocks, spool);
        boolean historical = entry.page().layout() == HISTORICAL;
        var elements = overlay(blocks, spool, ELEMENTS, historical ? CartographyLimits.ELEMENTS : Integer.MAX_VALUE, MapElement::id);
        var hotspots = overlay(blocks, spool, HOTSPOTS, historical ? CartographyLimits.HOTSPOTS : Integer.MAX_VALUE, MapHotspot::id);
        var regions = overlay(blocks, spool, REGIONS, historical ? CartographyLimits.WORLD_REGIONS : Integer.MAX_VALUE, MapWorldRegion::id);
        return new MapPage(header.id(), header.name(), header.width(), header.height(), header.projection(),
            new MapDrawing(raster.layer(), elements), hotspots, regions);
    }

    static List<Page> checkpoint(Connection connection, UUID map, CartographyDefinition book,
            CartographyDefinition previous, List<Page> priorIndex, boolean persist, int layout) throws SQLException, IOException {
        var indexes = new HashMap<String, Page>();
        for (var page : priorIndex) indexes.put(page.id(), page);
        var retained = new HashSet<String>();
        var result = new ArrayList<Page>();
        if (book != null) {
            var changed = previous == null ? null : book.indexedPages().changedOrdinals(previous.indexedPages()).orElse(null);
            if (changed != null && priorIndex.size() == book.pages().size()) {
                result.addAll(priorIndex);
                for (int ordinal : changed) {
                    result.set(ordinal, checkpointPage(connection, map, book.pages().get(ordinal),
                        previous.pages().get(ordinal), priorIndex.get(ordinal), persist, layout));
                }
                retained.addAll(indexes.keySet());
            } else {
                for (var page : book.pages()) {
                    retained.add(page.id());
                    var prior = indexes.get(page.id());
                    var old = previous == null || prior == null ? null : previous.page(page.id());
                    result.add(checkpointPage(connection, map, page, old, prior, persist, layout));
                }
            }
        }
        if (persist) prune(connection, map, retained, indexes.keySet());
        return result;
    }

    private static Page checkpointPage(Connection connection, UUID map, MapPage page, MapPage old, Page prior,
            boolean persist, int layout) throws SQLException, IOException {
        if (old == page) return prior;
        int previousLayout = prior == null ? layout : prior.layout();
        var before = prior == null ? Map.<Slot, Block>of() : entries(connection, map, page.id(), previousLayout);
        if (prior != null && !prior.index().equals(digest(before.values(), previousLayout))) {
            throw new IOException("Stored cartography page index differs from the previous draft");
        }
        var next = new TreeMap<Slot, Block>();
        var header = slot(HEADER, 0);
        next.put(header, store(connection, map, header, header(page), 1, 0, 0, persist));
        raster(connection, map, before, next, page.drawing().pixels(), old == null ? null : old.drawing().pixels(), persist);
        overlay(connection, map, before, next, ELEMENTS, page.drawing().elements(),
            old == null ? null : old.drawing().elements(), persist);
        overlay(connection, map, before, next, HOTSPOTS, page.hotspots(), old == null ? null : old.hotspots(), persist);
        overlay(connection, map, before, next, REGIONS, page.worldRegions(), old == null ? null : old.worldRegions(), persist);
        if (persist) replace(connection, map, page.id(), before, next, previousLayout, layout);
        return new Page(page.id(), digest(next.values(), layout), layout);
    }

    private static void raster(Connection connection, UUID map, Map<Slot, Block> before, Map<Slot, Block> next,
            PixelLayer current, PixelLayer previous, boolean persist) throws SQLException, IOException {
        if (previous == null) {
            var tiles = new ArrayList<PixelTile>(STRIPE_TILES);
            Slot currentSlot = null;
            for (var tile : current.tiles()) {
                var slot = rasterSlot(tile);
                if (currentSlot != null && !currentSlot.equals(slot)) {
                    next.put(currentSlot, storeStripe(connection, map, currentSlot, tiles, persist));
                    tiles.clear();
                }
                currentSlot = slot;
                tiles.add(tile);
            }
            if (currentSlot != null) next.put(currentSlot, storeStripe(connection, map, currentSlot, tiles, persist));
            return;
        }

        for (var block : before.values()) {
            if (block.kind() == RASTER.type()) next.put(block.slot(), block);
        }
        if (current == previous) return;

        var changed = new HashSet<Slot>();
        for (var tile : current.difference(previous).tiles()) changed.add(rasterSlot(tile));
        for (var slot : changed) {
            int row = Math.toIntExact(slot.row());
            int start = Math.toIntExact(Math.multiplyExact(slot.column(), STRIPE_TILES));
            var tiles = new ArrayList<PixelTile>(STRIPE_TILES);
            for (int x = start; x < start + STRIPE_TILES; x++) {
                var tile = current.tile(x, row);
                if (tile != null) tiles.add(tile);
            }
            if (tiles.isEmpty()) next.remove(slot);
            else next.put(slot, storeStripe(connection, map, slot, tiles, persist));
        }
    }

    private static Slot rasterSlot(PixelTile tile) {
        return new Slot(RASTER.type(), tile.tileY(), tile.tileX() / STRIPE_TILES);
    }

    private static Block storeStripe(Connection connection, UUID map, Slot slot, List<PixelTile> tiles, boolean persist)
            throws SQLException, IOException {
        var summary = summarize(tiles);
        return store(connection, map, slot, RASTER.encode(tiles), tiles.size(), summary.mask(), summary.bytes(), persist);
    }

    private static RasterSummary summarize(List<PixelTile> tiles) {
        int mask = 0;
        int bytes = 0;
        for (var tile : tiles) {
            mask |= 1 << (tile.tileX() % STRIPE_TILES);
            bytes += tile.encodedBytes();
        }
        return new RasterSummary(mask, bytes);
    }

    private static <T> void overlay(Connection connection, UUID map, Map<Slot, Block> before, Map<Slot, Block> next,
            Rows<T> codec, List<T> current, List<T> previous, boolean persist) throws SQLException, IOException {
        var retained = new IdentityHashMap<List<T>, Block>();
        if (previous != null) {
            var blocks = CartographyRows.freeze(previous).storageBlocks();
            for (int ordinal = 0; ordinal < blocks.size(); ordinal++) {
                var source = before.get(slot(codec.type(), ordinal));
                var rows = blocks.get(ordinal);
                if (source != null && source.count() == rows.size()) retained.put(rows, source);
            }
        }

        var blocks = CartographyRows.freeze(current).storageBlocks();
        for (int ordinal = 0; ordinal < blocks.size(); ordinal++) {
            var slot = slot(codec.type(), ordinal);
            var rows = blocks.get(ordinal);
            var reused = retained.get(rows);
            var block = reused == null ? store(connection, map, slot, codec.encode(rows), rows.size(), 0, 0, persist) : reused.at(slot);
            next.put(slot, block);
        }
    }

    private static <T> List<T> overlay(List<Source> source, DraftCartographySpool spool, Rows<T> codec, int maximum,
            Function<? super T, String> identity) throws IOException {
        var blocks = new ArrayList<List<T>>();
        int count = 0;
        for (var item : source) {
            var block = item.block();
            if (block.kind() != codec.type()) continue;
            if (block.slot().row() != blocks.size() || block.count() > maximum - count) throw new IOException("Invalid cartography overlay order");
            count += block.count();
            blocks.add(spool.rows(item.slice(), block.count(), codec, rows -> true));
        }
        return CartographyRows.fromStorageBlocks(blocks, identity);
    }

    private static final class RasterTiles extends AbstractList<PixelTile> {
        private record Stripe(Block block, List<PixelTile> tiles) {}

        private final List<Stripe> stripes;
        private final int[] stripeStarts;
        private final long bytes;

        private RasterTiles(List<Source> blocks, DraftCartographySpool spool) {
            stripes = new ArrayList<>();
            long encoded = 0;
            for (var entry : blocks) {
                var block = entry.block();
                if (block.kind() != RASTER.type()) continue;
                encoded = Math.addExact(encoded, block.tileBytes());
                var tiles = spool.rows(entry.slice(), block.count(), RASTER, rows -> validStripe(block, rows));
                stripes.add(new Stripe(block, tiles));
            }
            stripeStarts = new int[stripes.size() + 1];
            for (int ordinal = 0; ordinal < stripes.size(); ordinal++) {
                stripeStarts[ordinal + 1] = Math.addExact(stripeStarts[ordinal], stripes.get(ordinal).block().count());
            }
            bytes = encoded;
        }

        PixelLayer layer() {
            return PixelLayer.indexed(this, this::key, bytes, null);
        }

        @Override
        public int size() {
            return stripeStarts[stripeStarts.length - 1];
        }

        @Override
        public PixelTile get(int index) {
            int stripe = stripe(index);
            return stripes.get(stripe).tiles().get(index - stripeStarts[stripe]);
        }

        private int stripe(int index) {
            Objects.checkIndex(index, size());
            int match = Arrays.binarySearch(stripeStarts, index);
            return match < 0 ? -match - 2 : match;
        }

        private TileAddress key(int index) {
            int stripe = stripe(index);
            var block = stripes.get(stripe).block();
            int mask = block.mask();
            for (int skip = index - stripeStarts[stripe]; skip > 0; skip--) mask &= mask - 1;
            return new TileAddress(Math.addExact(Math.multiplyExact(block.slot().column(), STRIPE_TILES),
                Integer.numberOfTrailingZeros(mask)), block.slot().row());
        }

        private static boolean validStripe(Block block, List<PixelTile> tiles) {
            var summary = summarize(tiles);
            return summary.mask() == block.mask() && summary.bytes() == block.tileBytes()
                && tiles.stream().allMatch(tile -> rasterSlot(tile).equals(block.slot()));
        }
    }
}
