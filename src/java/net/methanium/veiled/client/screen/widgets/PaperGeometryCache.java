package net.methanium.veiled.client.screen.widgets;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.Function;

public final class PaperGeometryCache<P> {
    public record Key(int width, int height, long seed, boolean closeCorner, boolean rotateFill) {}
    private final int capacity;
    private final Function<Key, List<P>> create;
    private final LinkedHashMap<Key, List<P>> entries = new LinkedHashMap<>(16, 0.75f, true);

    public PaperGeometryCache(int capacity, Function<Key, List<P>> create) {
        if (capacity <= 0) throw new IllegalArgumentException("capacity");
        this.capacity = capacity;
        this.create = create;
    }
    public List<P> geometry(Key key) {
        var cached = entries.get(key);
        if (cached != null) return cached;
        var result = List.copyOf(create.apply(key));
        entries.put(key, result);
        while (entries.size() > capacity) entries.pollFirstEntry();
        return result;
    }
}
