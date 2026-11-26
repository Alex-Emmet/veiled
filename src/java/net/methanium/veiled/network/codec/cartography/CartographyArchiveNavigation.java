package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import net.methanium.veiled.map.cartography.model.CartographyPages;
import net.methanium.veiled.map.cartography.model.MapHotspotAction;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapPolygons;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

final class CartographyArchiveNavigation extends CartographyPages {
    private static final int CONNECTION_BYTES = Integer.BYTES * 2;

    private final CartographyFrameStore store;
    private final CartographyArchiveRegions[] regions;
    private final long[] connectionStarts;
    private final int[] connectionCounts;
    private final String sha256;

    static void write(RandomAccessFile file, List<MapPage> pages) throws IOException {
        var ordinals = pageOrdinals(pages);
        int[] counts = new int[pages.size()];
        eachConnection(pages, ordinals, (page, source, hotspot) -> counts[page]++);
        for (int count : counts) file.writeInt(count);
        for (var page : pages) CartographyArchiveRegions.write(file, page.worldRegions());

        long[] starts = new long[pages.size()];
        long end = file.getFilePointer();
        for (int page = 0; page < pages.size(); page++) {
            starts[page] = end;
            end += (long) counts[page] * CONNECTION_BYTES;
        }
        eachConnection(pages, ordinals, (page, source, hotspot) -> {
            file.seek(starts[page]);
            file.writeInt(source);
            file.writeInt(hotspot);
            starts[page] += CONNECTION_BYTES;
        });
        file.seek(end);
    }

    private static void eachConnection(List<MapPage> pages, Map<String, Integer> ordinals, ConnectionVisitor visitor)
            throws IOException {
        for (int source = 0; source < pages.size(); source++) {
            int ordinal = 0;
            for (var hotspot : pages.get(source).hotspots()) {
                var link = (MapHotspotAction.OpenPage) hotspot.action();
                var target = ordinals.get(link.pageId());
                if (target != null) {
                    visitor.accept(source, source, ordinal);
                    if (target != source) visitor.accept(target, source, ordinal);
                }
                ordinal++;
            }
        }
    }

    @FunctionalInterface
    private interface ConnectionVisitor {
        void accept(int page, int source, int hotspot) throws IOException;
    }

    CartographyArchiveNavigation(CartographyFrameStore store, long start, long end, List<MapPage> pages, String sha256) throws IOException {
        super(pages);
        this.store = store;
        this.sha256 = sha256;
        regions = new CartographyArchiveRegions[pages.size()];
        connectionStarts = new long[pages.size()];
        connectionCounts = new int[pages.size()];

        int headerBytes = pages.size() * Integer.BYTES;
        if (headerBytes > end - start) throw new IOException("Missing cartography archive navigation index");

        var header = ByteBuffer.wrap(store.read(start, headerBytes));
        long next = start + headerBytes;
        for (int page = 0; page < pages.size(); page++) {
            var rows = pages.get(page).worldRegions();
            long bytes = CartographyArchiveRegions.bytes(rows.size());
            if (bytes > end - next) throw new IOException("Invalid cartography archive region index bounds");
            regions[page] = new CartographyArchiveRegions(store, rows, next);
            next += bytes;
        }
        for (int page = 0; page < pages.size(); page++) {
            int count = header.getInt();
            long bytes = (long) count * CONNECTION_BYTES;
            if (count < 0 || count > CartographyLimits.PAGES * CartographyLimits.HOTSPOTS || bytes > end - next) {
                throw new IOException("Invalid cartography archive connection index bounds");
            }
            connectionCounts[page] = count;
            connectionStarts[page] = next;
            next += bytes;
        }
        if (next != end) throw new IOException("Trailing cartography archive bytes");
    }

    String sha256() { return sha256; }

    @Override
    public String matchingPage(String lastPageId, double x, double y, double z, MapPage replacement) {
        String best = null;
        long priority = CartographyArchiveRegions.NO_MATCH;
        try {
            for (int page = 0; page < size(); page++) {
                var id = get(page).id();
                boolean preferTie = best != null && !best.equals(lastPageId)
                    && (id.equals(lastPageId) || id.compareTo(best) < 0);
                long minimum = preferTie ? priority - 1 : priority;
                long candidate = replacement != null && id.equals(replacement.id())
                    ? replacementPriority(replacement, x, y, z, minimum) : regions[page].match(x, y, z, minimum);
                if (candidate > minimum) {
                    priority = candidate;
                    best = id;
                }
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not select a cartography page", failure);
        }
        return best;
    }

    private static long replacementPriority(MapPage page, double x, double y, double z, long best) {
        for (var region : page.worldRegions()) {
            if (region.priority() > best && region.contains(x, y, z)) best = region.priority();
        }
        return best;
    }

    @Override
    protected boolean containsRegion(int page, double x, double y, double z) {
        try {
            return regions[page].match(x, y, z, CartographyArchiveRegions.NO_MATCH) != CartographyArchiveRegions.NO_MATCH;
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not determine cartography region presence", failure);
        }
    }

    @Override
    public ConnectionWindow connections(String pageId, int offset, int limit) {
        int page = pageOrdinal(pageId);
        if (page < 0) return new ConnectionWindow(0, 0, List.of());

        int total = connectionCounts[page];
        int start = Math.clamp(offset, 0, Math.max(0, total - limit));
        int count = Math.min(limit, total - start);
        if (count == 0) return new ConnectionWindow(start, total, List.of());

        var rows = new ArrayList<Connection>(count);
        try {
            var index = ByteBuffer.wrap(store.read(connectionStarts[page] + (long) start * CONNECTION_BYTES,
                count * CONNECTION_BYTES));
            for (int row = 0; row < count; row++) {
                int source = index.getInt();
                int hotspot = index.getInt();
                if (source < 0 || source >= size()) throw new IOException("Invalid cartography connection source");

                var sourcePage = get(source);
                var hotspots = sourcePage.hotspots();
                if (hotspot < 0 || hotspot >= hotspots.size()) throw new IOException("Invalid cartography connection hotspot");

                var value = hotspots.get(hotspot);
                var link = (MapHotspotAction.OpenPage) value.action();
                boolean outgoing = source == page;
                if (outgoing ? page(link.pageId()) == null : !Objects.equals(pageId, link.pageId())) {
                    throw new IOException("Invalid cartography connection destination");
                }
                rows.add(outgoing
                    ? new Connection(link.pageId(), link.focus(), true, value.label())
                    : new Connection(sourcePage.id(), MapPolygons.interiorPoint(value.polygon()), false, value.label()));
            }
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read cartography connection window", failure);
        }
        return new ConnectionWindow(start, total, rows);
    }
}
