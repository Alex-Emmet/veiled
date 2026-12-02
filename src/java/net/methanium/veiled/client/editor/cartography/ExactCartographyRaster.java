package net.methanium.veiled.client.editor.cartography;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.util.AbstractList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.CancellationException;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.raster.TileAddress;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.network.codec.cartography.CartographyFrameStore;

public final class ExactCartographyRaster implements AutoCloseable {
    private final TileAddress[] coordinates;
    private final int[] offsets;
    private CartographyFrameStore store;
    private PixelLayer layer;
    private int count;
    private long receivedBytes;
    private int users;
    private boolean retired;

    ExactCartographyRaster(int tiles) {
        if (tiles < 0 || tiles > CartographyLimits.DOCUMENT_BYTES / 6) {
            throw new IllegalArgumentException("Editor exact raster exceeds its read bounds");
        }
        coordinates = new TileAddress[tiles];
        offsets = new int[tiles + 1];
        if (tiles == 0) layer = PixelLayer.empty();
    }

    int append(int offset, List<?> values, int replyBytes) throws IOException {
        acquire();
        try {
            if (offset != count || values.isEmpty() || values.size() > coordinates.length - count
                    || (receivedBytes += replyBytes) > CartographyLimits.DOCUMENT_BYTES) {
                throw new IOException("Editor exact raster exceeds its read bounds");
            }

            TileAddress prior = count == 0 ? null : coordinates[count - 1];
            for (var value : values) {
                if (!(value instanceof PixelTile tile) || prior != null && tile.address().compareTo(prior) <= 0) {
                    throw new IOException("Editor exact raster is not in tile order");
                }
                prior = tile.address();
            }

            if (store == null) store = new CartographyFrameStore();
            for (var value : values) {
                var tile = (PixelTile) value;
                coordinates[count] = tile.address();
                store.append(tile.pixels());
                offsets[count + 1] = offsets[count] + tile.encodedBytes();
                count++;
            }
            if (count == coordinates.length) layer = PixelLayer.indexed(new Tiles(), index -> coordinates[index], offsets[count], null);
            return count;
        } finally {
            release();
        }
    }

    public <T> T read(Function<PixelLayer, T> work) {
        acquire();
        try {
            return work.apply(Objects.requireNonNull(layer, "Editor exact raster has not finished"));
        } finally {
            release();
        }
    }

    private synchronized void acquire() {
        if (retired) throw new CancellationException();
        users++;
    }

    private synchronized void release() {
        users--;
        retireUnusedStore();
    }

    @Override
    public synchronized void close() {
        retired = true;
        retireUnusedStore();
    }

    private void retireUnusedStore() {
        if (retired && users == 0 && store != null) {
            store.close();
            store = null;
        }
    }

    private final class Tiles extends AbstractList<PixelTile> {
        @Override public int size() { return coordinates.length; }

        @Override
        public PixelTile get(int index) {
            var coordinate = coordinates[Objects.checkIndex(index, coordinates.length)];
            int start = offsets[index];
            try {
                return new PixelTile(Math.toIntExact(coordinate.x()), Math.toIntExact(coordinate.y()),
                    store.read(start, offsets[index + 1] - start));
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read editor exact raster scratch", failure);
            }
        }
    }
}
