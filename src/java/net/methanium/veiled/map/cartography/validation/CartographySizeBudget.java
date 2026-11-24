package net.methanium.veiled.map.cartography.validation;

import net.methanium.veiled.map.cartography.model.*;

import com.google.gson.Gson;
import java.io.IOException;
import java.io.OutputStream;
import java.io.OutputStreamWriter;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.util.*;
import net.methanium.veiled.map.persistence.MapJson;

/** Cache immutable pages rather than serializing an unchanged raster on each gesture. */
public final class CartographySizeBudget {
    private IdentityHashMap<MapPage, Long> sizes = new IdentityHashMap<>();

    public void requireWithinLimit(CartographyDefinition book) {
        if (encodedSize(book) > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
    }

    public long encodedSize(CartographyDefinition book) {
        var json = MapJson.create();
        var next = new IdentityHashMap<MapPage, Long>();
        var header = new CartographyDefinition(book.basePageId(), book.automaticPageSelection(), book.fallback(), List.of(), book.palette());
        long bytes = count(json, header).bytes + 16;
        for (var page : book.pages()) {
            Long size = sizes.get(page);
            if (size == null) {
                var encoded = count(json, page);
                size = encoded.bytes + 4 * (1 + encoded.lineBreaks) + 2;
            }
            next.put(page, size);
            bytes = Math.addExact(bytes, size);
        }
        sizes = next;
        return bytes;
    }

    static long completeSize(CartographyDefinition book) {
        return count(MapJson.create(), book).bytes;
    }

    private static EncodedSize count(Gson gson, Object value) {
        var size = new EncodedSize();
        try (var writer = new OutputStreamWriter(size, StandardCharsets.UTF_8)) {
            gson.toJson(value, writer);
        } catch (IOException failure) {
            throw new UncheckedIOException(failure);
        }
        return size;
    }

    private static final class EncodedSize extends OutputStream {
        private long bytes;
        private long lineBreaks;

        @Override public void write(int value) {
            bytes++;
            if (value == '\n') lineBreaks++;
        }

        @Override public void write(byte[] value, int offset, int length) {
            bytes += length;
            for (int i = offset; i < offset + length; i++) {
                if (value[i] == '\n') lineBreaks++;
            }
        }
    }
}
