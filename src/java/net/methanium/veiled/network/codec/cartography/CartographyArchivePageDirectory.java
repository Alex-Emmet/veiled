package net.methanium.veiled.network.codec.cartography;

import java.io.IOException;
import java.io.RandomAccessFile;
import java.io.UncheckedIOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Objects;
import java.util.TreeMap;
import net.methanium.veiled.map.cartography.model.CartographyPageSection;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;

final class CartographyArchivePageDirectory implements CartographyPageSection.PageSource {
    private static final int SLOT_BYTES = 3 * Long.BYTES;
    private static final int ID_SLOT_BYTES = CartographyLimits.ID_LENGTH + Integer.BYTES;

    @FunctionalInterface
    interface PageWriter {
        void write(RandomAccessFile file, MapPage page) throws IOException;
    }

    @FunctionalInterface
    interface PageReader {
        MapPage read(long first, long end) throws IOException;
    }

    record Slot(long first, long end, long cumulativeBytes) {}

    private final CartographyFrameStore store;
    private final long directory;
    private final long identityIndex;
    private final long pageData;
    private final long navigation;
    private final int count;
    private final PageReader reader;

    static void write(RandomAccessFile file, List<MapPage> pages, PageWriter writer) throws IOException {
        long header = file.getFilePointer();
        long slots = header + Long.BYTES;
        long identity = slots + (long) pages.size() * SLOT_BYTES;
        file.seek(identity + (long) pages.size() * ID_SLOT_BYTES);

        int ordinal = 0;
        long size = 0;
        var ids = new TreeMap<String, Integer>();
        for (var page : pages) {
            if (!CartographyValidator.validId(page.id()) || ids.put(page.id(), ordinal) != null)
                throw new IOException("Invalid or duplicate cartography page identity");

            long start = file.getFilePointer();
            writer.write(file, page);
            long end = file.getFilePointer();
            size = Math.addExact(size, Math.addExact(end - start, 1024));
            file.seek(slots + (long) ordinal++ * SLOT_BYTES);
            file.writeLong(start);
            file.writeLong(end);
            file.writeLong(size);
            file.seek(end);
        }

        long navigation = file.getFilePointer();
        file.seek(identity);
        for (var entry : ids.entrySet()) {
            var id = entry.getKey().getBytes(StandardCharsets.US_ASCII);
            file.write(id);
            file.write(new byte[CartographyLimits.ID_LENGTH - id.length]);
            file.writeInt(entry.getValue());
        }
        file.seek(header);
        file.writeLong(navigation);
        file.seek(navigation);
    }

    CartographyArchivePageDirectory(CartographyFrameStore store, long first, long end, int count,
            PageReader reader) throws IOException {
        this.store = store;
        this.count = count;
        this.reader = reader;
        directory = first + Long.BYTES;
        identityIndex = directory + (long) count * SLOT_BYTES;
        pageData = identityIndex + (long) count * ID_SLOT_BYTES;
        if (pageData < directory || pageData >= end) throw new IOException("Invalid cartography page directory");
        navigation = ByteBuffer.wrap(store.read(first, Long.BYTES)).getLong();
        if (navigation <= pageData || navigation >= end) throw new IOException("Invalid cartography page data bounds");
    }

    long navigation() { return navigation; }

    CartographyPageSection section() {
        var section = CartographyPageSection.indexed(count, this);
        section.admissionBytes();
        return section;
    }

    int ordinal(String id) {
        if (!CartographyValidator.validId(id)) return -1;

        int low = 0;
        int high = count - 1;
        try {
            while (low <= high) {
                int middle = (low + high) >>> 1;
                byte[] entry = store.read(identityIndex + (long) middle * ID_SLOT_BYTES, ID_SLOT_BYTES);
                int length = 0;
                while (length < CartographyLimits.ID_LENGTH && entry[length] != 0) length++;
                String current = new String(entry, 0, length, StandardCharsets.US_ASCII);
                int order = current.compareTo(id);
                if (order < 0) low = middle + 1;
                else if (order > 0) high = middle - 1;
                else return Objects.checkIndex(ByteBuffer.wrap(entry).getInt(CartographyLimits.ID_LENGTH), count);
            }
            return -1;
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read cartography page identity", failure);
        }
    }

    @Override public MapPage page(int ordinal) {
        long offset = slotOffset(ordinal);
        return store.cached(offset, 1024, () -> {
            try {
                var slot = slot(offset);
                return List.of(reader.read(slot.first(), slot.end()));
            } catch (IOException failure) {
                throw new UncheckedIOException("Could not read cartography page", failure);
            }
        }).getFirst();
    }

    @Override public long admissionBytes(int first, int pages) {
        try {
            long end = slot(slotOffset(first + pages - 1)).cumulativeBytes();
            long start = first == 0 ? 0 : slot(slotOffset(first - 1)).cumulativeBytes();
            if (end <= start) throw new IOException("Invalid cartography page size index");
            return end - start;
        } catch (IOException failure) {
            throw new UncheckedIOException("Could not read cartography page size", failure);
        }
    }

    private long slotOffset(int ordinal) {
        return directory + (long) Objects.checkIndex(ordinal, count) * SLOT_BYTES;
    }

    private Slot slot(long offset) throws IOException {
        var data = ByteBuffer.wrap(store.read(offset, SLOT_BYTES));
        var slot = new Slot(data.getLong(), data.getLong(), data.getLong());
        if (slot.first() < pageData || slot.end() <= slot.first() || slot.end() > navigation
                || slot.cumulativeBytes() < slot.end() - slot.first()) {
            throw new IOException("Invalid cartography page location");
        }
        return slot;
    }
}
