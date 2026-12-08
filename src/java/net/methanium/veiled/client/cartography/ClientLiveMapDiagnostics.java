package net.methanium.veiled.client.cartography;

import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Result;
import net.methanium.veiled.client.screen.cartography.support.CartographyValidationCache.Status;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.payload.spatial.LiveMapPagesProtocol.Diagnostics;

final class ClientLiveMapDiagnostics {
    private static final int CACHED_PAGES = 256;
    private static final Result PENDING = new Result(Status.PENDING, Set.of());
    private static final Result FAILED = new Result(Status.FAILED, Set.of());

    private final LinkedHashMap<String, Boolean> known = new LinkedHashMap<>(32, 0.75f, true);
    private List<String> visible = List.of();
    private Set<String> failed = Set.of();
    private boolean requested;
    private int retryAt;

    void visible(List<String> pageIds) { visible = pageIds; }

    Result status(String id) {
        requested = true;
        var invalid = known.get(id);
        if (invalid != null) return new Result(Status.READY, invalid ? Set.of(id) : Set.of());
        return failed.contains(id) ? FAILED : PENDING;
    }

    Diagnostics next(String selected, int tick) {
        if (!requested || tick < retryAt) return null;
        var candidates = new LinkedHashSet<String>();
        candidates.add(selected);
        candidates.addAll(visible);
        var unknown = candidates.stream().filter(id -> !known.containsKey(id))
            .limit(CartographyLimits.PAGE_HEADER_WINDOW).toList();
        return unknown.isEmpty() ? null : new Diagnostics(unknown);
    }

    void accept(Diagnostics query, Set<?> invalid) {
        for (String id : query.pageIds()) known.put(id, invalid.contains(id));
        while (known.size() > CACHED_PAGES) known.pollFirstEntry();
        failed = Set.of();
    }

    void fail(Diagnostics query, int tick) {
        retryAt = tick + 20;
        failed = Set.copyOf(query.pageIds());
    }
}
