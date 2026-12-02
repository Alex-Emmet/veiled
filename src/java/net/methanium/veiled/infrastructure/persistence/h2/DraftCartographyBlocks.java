package net.methanium.veiled.infrastructure.persistence.h2;

import static net.methanium.veiled.infrastructure.persistence.h2.DraftCartographyCodec.*;
import static net.methanium.veiled.infrastructure.persistence.h2.DraftCartographyIndex.*;

import java.io.IOException;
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
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapDrawing;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.codec.cartography.CartographyFrameStore;

final class DraftCartographyBlocks {
    record Page(String id, String index) {
        Page {
            if (!CartographyValidator.validId(id) || !validDigest(index)) throw new IllegalArgumentException("Invalid cartography page index");
        }
    }

    private record Source(Block block, DraftCartographySpool.Slice slice, Header header) {}
    private record RasterSummary(int mask, int bytes) {}

    private DraftCartographyBlocks() {}

    static List<MapPage> open(Connection connection, UUID map, List<Page> pages) throws SQLException, IOException {
        var store = new CartographyFrameStore();
        var spool = new DraftCartographySpool(store);
        boolean opened = false;
        try {
            var result = new ArrayList<MapPage>(pages.size());
            for (var page : pages) {
                var blocks = DraftCartographyIndex.open(connection, map, page.id(), loaded -> {
                    var block = loaded.block();
                    if (block.kind() == HEADER) return new Source(block, null, header(loaded.payload()));
                    return new Source(block, spool.slice(loaded.payload()), null);
                });
                if (blocks.isEmpty() || !page.index().equals(digest(blocks.stream().map(Source::block).toList()))) {
                    throw new IOException("Cartography page index does not match the draft root");
                }
                var header = blocks.getFirst().header();
                if (header == null || !page.id().equals(header.id())) throw new IOException("Missing cartography page header " + page.id());
                var raster = new RasterTiles(blocks, spool);
                var elements = overlay(blocks, spool, ELEMENTS, CartographyLimits.ELEMENTS, MapElement::id);
                var hotspots = overlay(blocks, spool, HOTSPOTS, CartographyLimits.HOTSPOTS, MapHotspot::id);
                var regions = overlay(blocks, spool, REGIONS, CartographyLimits.WORLD_REGIONS, MapWorldRegion::id);
                result.add(new MapPage(header.id(), header.name(), header.width(), header.height(), header.projection(),
                    new MapDrawing(raster.layer(), elements), hotspots, regions));
            }
            opened = true;
            return result;
        } finally {
            if (!opened) store.close();
        }
    }

    static List<Page> checkpoint(Connection connection, UUID map, CartographyDefinition book,
            CartographyDefinition previous, List<Page> priorIndex) throws SQLException, IOException {
        var indexes = new HashMap<String, Page>();
        for (var page : priorIndex) indexes.put(page.id(), page);
        var retained = new HashSet<String>();
        var result = new ArrayList<Page>();
        if (book != null) {
            for (var page : book.pages()) {
                retained.add(page.id());
                var prior = indexes.get(page.id());
                var old = previous == null || prior == null ? null : previous.page(page.id());
                if (old == page) {
                    result.add(prior);
                    continue;
                }

                var before = prior == null ? Map.<Integer, Block>of() : entries(connection, map, page.id());
                if (prior != null && !prior.index().equals(digest(before.values()))) {
                    throw new IOException("Stored cartography page index differs from the previous draft");
                }
                var next = new TreeMap<Integer, Block>();
                next.put(HEADER, store(connection, map, HEADER, header(page), 1, 0, 0));
                raster(connection, map, before, next, page.drawing().pixels(), old == null ? null : old.drawing().pixels());
                overlay(connection, map, before, next, ELEMENTS, page.drawing().elements(),
                    old == null ? null : old.drawing().elements());
                overlay(connection, map, before, next, HOTSPOTS, page.hotspots(), old == null ? null : old.hotspots());
                overlay(connection, map, before, next, REGIONS, page.worldRegions(), old == null ? null : old.worldRegions());
                replace(connection, map, page.id(), before, next);
                result.add(new Page(page.id(), digest(next.values())));
            }
        }
        prune(connection, map, retained, indexes.keySet());
        return result;
    }

    private static void raster(Connection connection, UUID map, Map<Integer, Block> before, Map<Integer, Block> next,
            PixelLayer current, PixelLayer previous) throws SQLException, IOException {
        if (previous == null) {
            var stripes = new TreeMap<Integer, List<PixelTile>>();
            for (var tile : current.tiles()) {
                stripes.computeIfAbsent(rasterSlot(tile), ignored -> new ArrayList<>()).add(tile);
            }
            for (var stripe : stripes.entrySet()) {
                var block = storeStripe(connection, map, stripe.getKey(), stripe.getValue());
                next.put(block.slot(), block);
            }
            return;
        }

        for (var block : before.values()) {
            if (block.kind() == RASTER.type()) next.put(block.slot(), block);
        }
        if (current == previous) return;

        var changed = new HashSet<Integer>();
        for (var tile : current.difference(previous).tiles()) changed.add(rasterSlot(tile));
        for (int slot : changed) {
            int stripe = slot - slot(RASTER.type(), 0);
            int row = stripe / STRIPES_PER_ROW;
            int start = stripe % STRIPES_PER_ROW * STRIPE_TILES;
            var tiles = new ArrayList<PixelTile>(STRIPE_TILES);
            for (int x = start; x < start + STRIPE_TILES; x++) {
                var tile = current.tile(x, row);
                if (tile != null) tiles.add(tile);
            }
            if (tiles.isEmpty()) next.remove(slot);
            else next.put(slot, storeStripe(connection, map, slot, tiles));
        }
    }

    private static int rasterSlot(PixelTile tile) {
        return slot(RASTER.type(), tile.tileY() * STRIPES_PER_ROW + tile.tileX() / STRIPE_TILES);
    }

    private static Block storeStripe(Connection connection, UUID map, int slot, List<PixelTile> tiles)
            throws SQLException, IOException {
        var summary = summarize(tiles);
        return store(connection, map, slot, RASTER.encode(tiles), tiles.size(), summary.mask(), summary.bytes());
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

    private static <T> void overlay(Connection connection, UUID map, Map<Integer, Block> before, Map<Integer, Block> next,
            Rows<T> codec, List<T> current, List<T> previous) throws SQLException, IOException {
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
            int slot = slot(codec.type(), ordinal);
            var rows = blocks.get(ordinal);
            var reused = retained.get(rows);
            var block = reused == null ? store(connection, map, slot, codec.encode(rows), rows.size(), 0, 0) : reused.at(slot);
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
            count += block.count();
            if (block.ordinal() != blocks.size() || count > maximum) throw new IOException("Invalid cartography overlay order");
            blocks.add(spool.rows(item.slice(), block.count(), codec, rows -> true));
        }
        return CartographyRows.fromStorageBlocks(blocks, identity);
    }

    private static final class RasterTiles extends AbstractList<PixelTile> {
        private record Stripe(Block block, List<PixelTile> tiles) {}

        private final List<Stripe> stripes;
        private final int[] stripeStarts;
        private final int[] rowStarts = new int[TILE_SIDE + 1];
        private final long bytes;

        private RasterTiles(List<Source> blocks, DraftCartographySpool spool) {
            stripes = new ArrayList<>();
            long encoded = 0;
            for (var entry : blocks) {
                var block = entry.block();
                if (block.kind() != RASTER.type()) continue;
                rowStarts[block.ordinal() / STRIPES_PER_ROW + 1] += block.count();
                encoded += block.tileBytes();
                var tiles = spool.rows(entry.slice(), block.count(), RASTER, rows -> validStripe(block, rows));
                stripes.add(new Stripe(block, tiles));
            }
            stripeStarts = new int[stripes.size() + 1];
            for (int ordinal = 0; ordinal < stripes.size(); ordinal++) {
                stripeStarts[ordinal + 1] = stripeStarts[ordinal] + stripes.get(ordinal).block().count();
            }
            for (int row = 1; row < rowStarts.length; row++) rowStarts[row] += rowStarts[row - 1];
            bytes = encoded;
        }

        PixelLayer layer() {
            return PixelLayer.indexed(this, rowStarts, this::key, bytes);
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

        private int key(int index) {
            int stripe = stripe(index);
            var block = stripes.get(stripe).block();
            int mask = block.mask();
            for (int skip = index - stripeStarts[stripe]; skip > 0; skip--) mask &= mask - 1;
            return block.ordinal() * STRIPE_TILES + Integer.numberOfTrailingZeros(mask);
        }

        private static boolean validStripe(Block block, List<PixelTile> tiles) {
            var summary = summarize(tiles);
            return summary.mask() == block.mask() && summary.bytes() == block.tileBytes()
                && tiles.stream().allMatch(tile -> rasterSlot(tile) == block.slot());
        }
    }
}
