package net.methanium.veiled.map.cartography;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.methanium.veiled.map.MapJson;

/** Cache immutable pages rather than serializing an unchanged raster on each gesture. */
public final class CartographySizeBudget {
    private IdentityHashMap<MapPage, Integer> sizes = new IdentityHashMap<>();

    public void requireWithinLimit(CartographyDefinition book) {
        var json = MapJson.create();
        var next = new IdentityHashMap<MapPage, Integer>();
        int bytes = json.toJson(new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), List.of()))
            .getBytes(StandardCharsets.UTF_8).length + 16;
        for (var page : book.pages()) {
            Integer size = sizes.get(page);
            if (size == null) {
                String serialized = json.toJson(page);
                size = serialized.getBytes(StandardCharsets.UTF_8).length + 4 * (1 + (int) serialized.chars().filter(c -> c == '\n').count()) + 2;
            }
            next.put(page, size); bytes += size;
            if (bytes > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
        }
        sizes = next;
    }
}
