package net.methanium.veiled.client.screen.cartography.render;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.concurrent.CompletionException;
import java.util.function.Function;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;

final class MapOverlayCache<T> {
    private static final int READ_ROWS = 64;
    private static final int CACHE_ROWS = 1024;

    private record Row<T>(int ordinal, T value) {}
    private record Read<T>(long generation, WorldIoExecutor.CancellableSubmission<List<Row<T>>> work) {}

    private final Function<T, MapOverlayIndex.Entry> metadata;
    private final LinkedHashMap<Integer, T> rows = new LinkedHashMap<>(16, 0.75f, true);
    private List<T> source;
    private MapOverlayIndex index;
    private WorldIoExecutor.CancellableSubmission<MapOverlayIndex> indexing;
    private Read<T> loading;
    private List<Integer> wanted = List.of();
    private int selection = -1;
    private long generation;

    MapOverlayCache(Function<T, MapOverlayIndex.Entry> metadata) { this.metadata = metadata; }

    MapOverlayIndex select(List<T> next) {
        if (source != next) {
            clear();
            source = next;
        }
        if (indexing != null && indexing.workerFinished().isDone()) {
            index = completed(indexing);
            indexing = null;
        }
        if (index == null && indexing == null && !next.isEmpty()) {
            var work = MapRenderWorker.shared.submitCancellable(() -> new MapOverlayIndex(next, metadata), () -> {});
            if (work.admitted()) indexing = work;
        }
        return index;
    }

    T row(int ordinal) { return rows.get(ordinal); }

    void request(List<Integer> candidates, int selected) {
        if (!wanted.equals(candidates) || selection != selected) {
            wanted = candidates;
            selection = selected;
            generation++;
            if (loading != null) loading.work().cancel();
        }
        if (loading != null && loading.work().workerFinished().isDone()) {
            var loaded = loading.generation() == generation ? completed(loading.work()) : null;
            loading = null;
            if (loaded != null) {
                for (var row : loaded) rows.put(row.ordinal(), row.value());
                while (rows.size() > CACHE_ROWS) rows.pollFirstEntry();
            }
        }
        if (loading != null) return;
        var missing = new ArrayList<Integer>(READ_ROWS);
        if (selected >= 0 && !rows.containsKey(selected)) missing.add(selected);
        for (int ordinal : candidates) {
            if (missing.size() >= READ_ROWS) break;
            if (ordinal != selected && !rows.containsKey(ordinal)) missing.add(ordinal);
        }
        if (missing.isEmpty()) return;
        var input = source;
        var work = MapRenderWorker.shared.<List<Row<T>>>submitCancellable(() -> {
            var result = new ArrayList<Row<T>>(missing.size());
            for (int ordinal : missing) result.add(new Row<>(ordinal, input.get(ordinal)));
            return result;
        }, () -> {});
        if (work.admitted()) loading = new Read<>(generation, work);
    }

    void release(List<T> released) {
        if (source == released) clear();
    }

    void clear() {
        if (indexing != null) indexing.cancel();
        if (loading != null) loading.work().cancel();
        indexing = null;
        loading = null;
        source = null;
        index = null;
        wanted = List.of();
        selection = -1;
        generation++;
        rows.clear();
    }

    private static <R> R completed(WorldIoExecutor.CancellableSubmission<R> work) {
        try {
            return work.completion().join();
        } catch (CompletionException failure) {
            System.getLogger(MapOverlayCache.class.getName()).log(System.Logger.Level.WARNING, "Unable to read cartography overlays", failure);
            return null;
        }
    }
}
