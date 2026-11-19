package net.methanium.veiled.map.cartography.validation;

import net.methanium.veiled.map.cartography.model.*;

import java.nio.charset.StandardCharsets;
import java.util.*;
import net.methanium.veiled.map.persistence.MapJson;

/** Cache immutable pages rather than serializing an unchanged raster on each gesture. */
public final class CartographySizeBudget {
    private IdentityHashMap<MapPage, Integer> sizes = new IdentityHashMap<>();

    public void requireWithinLimit(CartographyDefinition book) {
        if (encodedSize(book) > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
    }

    public long encodedSize(CartographyDefinition book) {
        var json = MapJson.create();
        var next = new IdentityHashMap<MapPage, Integer>();
        long bytes = json.toJson(new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), List.of(), book.palette()))
            .getBytes(StandardCharsets.UTF_8).length + 16;
        for (var page : book.pages()) {
            Integer size = sizes.get(page);
            if (size == null) {
                String serialized = json.toJson(page);
                size = serialized.getBytes(StandardCharsets.UTF_8).length + 4 * (1 + (int) serialized.chars().filter(c -> c == '\n').count()) + 2;
            }
            next.put(page, size); bytes += size;
        }
        sizes = next;
        return bytes;
    }
}
