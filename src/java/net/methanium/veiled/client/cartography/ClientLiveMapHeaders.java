package net.methanium.veiled.client.cartography;

import java.util.LinkedHashMap;
import java.util.List;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderRow;
import net.methanium.veiled.network.codec.cartography.EditorCartographyPagesCodec.HeaderWindow;
import net.methanium.veiled.network.codec.cartography.LiveMapPagesCodec.RootDocument;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Header;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Headers;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Query;

final class ClientLiveMapHeaders {
    private static final int CACHED_HEADERS = 96;

    private final RootDocument root;
    private final LinkedHashMap<String, HeaderRow> known = new LinkedHashMap<>(32, 0.75f, true);
    private String loadedSearch;
    private HeaderWindow loaded;
    private Headers requested;
    private String target;
    private String missing;

    ClientLiveMapHeaders(RootDocument root) {
        this.root = root;
    }

    int total() { return root.initial().total(); }

    MapPage page(String id) {
        var row = known.get(id);
        return row == null ? root.book().page(id) : row.page();
    }

    int outgoing(String id) {
        var row = known.get(id);
        return row == null ? root.outgoing().getOrDefault(id, 0) : row.counts().links();
    }

    void request(String id) {
        if (page(id) == null && !id.equals(missing)) target = id;
    }

    boolean missing(String id) { return id.equals(missing); }

    HeaderWindow window(String search, int offset, int rows) {
        var available = search.equals(loadedSearch) ? loaded : null;
        if (search.isEmpty() && (available == null || offset < available.first() && offset < root.initial().rows().size()))
            available = root.initial();
        int total = available == null ? total() : available.total();
        int first = Math.min(offset, total);
        List<HeaderRow> visible = List.of();
        int needed = Math.min(rows, total - first);
        if (available != null && first >= available.first() && first - available.first() <= available.rows().size()) {
            int start = first - available.first();
            visible = available.rows().subList(start, start + Math.min(needed, available.rows().size() - start));
        }
        requested = available != null && visible.size() == needed ? null : new Headers(search, offset);
        return new HeaderWindow(first, total, visible);
    }

    Query next() {
        if (target != null && page(target) == null) return new Header(target);
        target = null;
        return requested;
    }

    boolean accept(Headers query, HeaderWindow window) {
        if (!query.equals(requested) || window.first() != Math.min(query.offset(), window.total()) || window.total() > total()
                || query.search().isEmpty() && window.total() != total()
                || window.rows().size() != Math.min(EditorCartographyPagesCodec.HEADER_WINDOW, window.total() - window.first())) return false;
        var ids = new java.util.HashSet<String>();
        for (int i = 0; i < window.rows().size(); i++) {
            var row = window.rows().get(i);
            if (row.ordinal() >= total() || !ids.add(row.page().id())
                    || query.search().isEmpty() && row.ordinal() != window.first() + i) return false;
        }
        loadedSearch = query.search();
        loaded = window;
        requested = null;
        window.rows().forEach(this::remember);
        return true;
    }

    boolean accept(Header query, HeaderRow row) {
        if (!query.id().equals(target)) return false;
        if (row != null && (!row.page().id().equals(query.id()) || row.ordinal() >= total())) return false;
        target = null;
        missing = row == null ? query.id() : null;
        if (row != null) remember(row);
        return true;
    }

    private void remember(HeaderRow row) {
        known.put(row.page().id(), row);
        if (known.size() > CACHED_HEADERS) known.pollFirstEntry();
    }
}
