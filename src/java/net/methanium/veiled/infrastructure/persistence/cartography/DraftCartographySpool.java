package net.methanium.veiled.infrastructure.persistence.cartography;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import net.methanium.veiled.network.codec.cartography.CartographyFrameStore;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.CartographyWeight;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;

record DraftCartographySpool(CartographyFrameStore store) {
    record Slice(long offset, int bytes) {}

    Slice slice(byte[] bytes) throws IOException {
        return new Slice(store.append(bytes), bytes.length);
    }

    <T> List<T> rows(Slice slice, int records, DraftCartographyCodec.Rows<T> codec, Predicate<List<T>> validates) {
        class Rows extends AbstractList<T> implements CartographyRows.WeightedBlock {
            @Override public CartographyWeight accountingWeight() {
                return new CartographyWeight(slice.bytes(), records,
                    Math.multiplyExact(records, (long) CartographyLimits.POLYGON_VERTICES));
            }

            @Override public int size() { return records; }

            @Override
            public T get(int index) {
                int row = Objects.checkIndex(index, records);
                return store.cached(slice.offset(), slice.bytes() * 4 + records * 128,
                    () -> decodeRows(slice, records, codec, validates)).get(row);
            }
        }
        return new Rows();
    }

    private <T> List<T> decodeRows(Slice slice, int records, DraftCartographyCodec.Rows<T> codec, Predicate<List<T>> validates) {
        try {
            var rows = codec.decode(store.read(slice.offset(), slice.bytes()), records);
            if (!validates.test(rows)) throw new IOException("Cartography block does not match its index");
            return rows;
        } catch (IOException invalid) {
            throw new UncheckedIOException("Could not load named draft cartography block", invalid);
        }
    }

}
