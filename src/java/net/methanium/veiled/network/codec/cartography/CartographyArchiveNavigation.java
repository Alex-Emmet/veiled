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
    private static final int PAGE_SLOT_BYTES = Long.BYTES * 2 + Integer.BYTES;

    private record Navigation(CartographyArchiveRegions regions, long connectionStart, int connections) {}

    @FunctionalInterface
    private interface NavigationIndex {
        Navigation page(int ordinal) throws IOException;
    }

    private final CartographyFrameStore store;
    private final NavigationIndex navigation;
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

    static void writeIndexed(RandomAccessFile file, List<MapPage> pages) throws IOException {
        var ordinals = pageOrdinals(pages);
        int[] counts = new int[pages.size()];
        eachConnection(pages, ordinals, (page, source, hotspot) -> counts[page] = Math.incrementExact(counts[page]));

        long directory = file.getFilePointer();
        long regions = directory + (long) pages.size() * PAGE_SLOT_BYTES;
        long links = regions;
        for (var page : pages) links = Math.addExact(links, CartographyArchiveRegions.bytes(page.worldRegions().size()));

        long[] cursors = new long[pages.size()];
        long end = links;
        for (int ordinal = 0; ordinal < pages.size(); ordinal++) {
            var page = pages.get(ordinal);
            file.seek(directory + (long) ordinal * PAGE_SLOT_BYTES);
            file.writeLong(regions);
            file.writeLong(end);
            file.writeInt(counts[ordinal]);
            cursors[ordinal] = end;
            end = Math.addExact(end, (long) counts[ordinal] * CONNECTION_BYTES);

            file.seek(regions);
            CartographyArchiveRegions.write(file, page.worldRegions());
            regions = file.getFilePointer();
        }

        eachConnection(pages, ordinals, (page, source, hotspot) -> {
            file.seek(cursors[page]);
            file.writeInt(source);
            file.writeInt(hotspot);
            cursors[page] += CONNECTION_BYTES;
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
        var regions = new CartographyArchiveRegions[pages.size()];
        var indexedPages = new Navigation[pages.size()];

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
            indexedPages[page] = new Navigation(regions[page], next, count);
            next += bytes;
        }
        if (next != end) throw new IOException("Trailing cartography archive bytes");
        navigation = ordinal -> indexedPages[ordinal];
    }

    CartographyArchiveNavigation(CartographyFrameStore store, CartographyArchivePageDirectory directory,
            long end, String sha256) throws IOException {
        super(directory.section(), directory::ordinal);
        this.store = store;
        this.sha256 = sha256;
        long first = directory.navigation();
        long start = first + (long) size() * PAGE_SLOT_BYTES;
        if (start > end) throw new IOException("Invalid cartography navigation directory");
        navigation = ordinal -> {
            var bytes = ByteBuffer.wrap(store.read(first + (long) ordinal * PAGE_SLOT_BYTES, PAGE_SLOT_BYTES));
            long regions = bytes.getLong();
            long links = bytes.getLong();
            int count = bytes.getInt();
            var page = get(ordinal);
            long regionBytes = CartographyArchiveRegions.bytes(page.worldRegions().size());
            if (regions < start || links < regions || regionBytes > links - regions || links > end
                    || count < 0 || (long) count * CONNECTION_BYTES > end - links) {
                throw new IOException("Invalid cartography navigation page");
            }
            return new Navigation(new CartographyArchiveRegions(store, page.worldRegions(), regions), links, count);
        };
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
                    ? replacementPriority(replacement, x, y, z, minimum) : navigation.page(page).regions().match(x, y, z, minimum);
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
            return navigation.page(page).regions().match(x, y, z, CartographyArchiveRegions.NO_MATCH) != CartographyArchiveRegions.NO_MATCH;
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not determine cartography region presence", failure);
        }
    }

    @Override
    public ConnectionWindow connections(String pageId, int offset, int limit) {
        int page = pageOrdinal(pageId);
        if (page < 0) return new ConnectionWindow(0, 0, List.of());

        try {
            var navigationPage = navigation.page(page);
            int total = navigationPage.connections();
            int start = Math.clamp(offset, 0, Math.max(0, total - limit));
            int count = Math.min(limit, total - start);
            if (count == 0) return new ConnectionWindow(start, total, List.of());

            var rows = new ArrayList<Connection>(count);
            var index = ByteBuffer.wrap(store.read(navigationPage.connectionStart() + (long) start * CONNECTION_BYTES,
                Math.multiplyExact(count, CONNECTION_BYTES)));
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
            return new ConnectionWindow(start, total, rows);
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read cartography connection window", failure);
        }
    }
}
