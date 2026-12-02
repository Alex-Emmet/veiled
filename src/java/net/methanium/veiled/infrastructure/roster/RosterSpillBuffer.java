package net.methanium.veiled.infrastructure.roster;

import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.nio.file.Path;
import java.util.LinkedHashMap;

final class RosterSpillBuffer implements AutoCloseable {
    private static final int PAGE_BYTES = 8192;
    private static final int MAX_PAGES = 32;

    private static final class Page {
        final byte[] data = new byte[PAGE_BYTES];
        boolean dirty;
    }

    private final RandomAccessFile file;
    private final LinkedHashMap<Long, Page> pages = new LinkedHashMap<>(MAX_PAGES, .75f, true);
    private long position;
    private long length;

    final DataInputStream input = new DataInputStream(new InputStream() {
        @Override
        public int read() throws IOException {
            if (position >= length) return -1;
            var page = page();
            return page.data[(int) (position++ % PAGE_BYTES)] & 0xff;
        }

        @Override
        public int read(byte[] target, int offset, int size) throws IOException {
            if (size == 0) return 0;
            if (position >= length) return -1;
            var page = page();
            int start = (int) (position % PAGE_BYTES);
            int count = (int) Math.min(length - position, Math.min(size, PAGE_BYTES - start));
            System.arraycopy(page.data, start, target, offset, count);
            position += count;
            return count;
        }
    });

    final DataOutputStream output = new DataOutputStream(new OutputStream() {
        @Override
        public void write(int value) throws IOException {
            var page = page();
            page.data[(int) (position % PAGE_BYTES)] = (byte) value;
            page.dirty = true;
            position = Math.incrementExact(position);
            length = Math.max(length, position);
        }

        @Override
        public void write(byte[] source, int offset, int size) throws IOException {
            while (size > 0) {
                var page = page();
                int start = (int) (position % PAGE_BYTES);
                int count = Math.min(size, PAGE_BYTES - start);
                System.arraycopy(source, offset, page.data, start, count);
                page.dirty = true;
                position = Math.addExact(position, count);
                length = Math.max(length, position);
                offset += count;
                size -= count;
            }
        }
    });

    RosterSpillBuffer(Path path) throws IOException {
        file = new RandomAccessFile(path.toFile(), "rw");
    }

    long length() {
        return length;
    }

    void seek(long position) {
        this.position = position;
    }

    private Page page() throws IOException {
        long base = position - position % PAGE_BYTES;
        var page = pages.get(base);
        if (page != null) return page;

        if (pages.size() == MAX_PAGES) {
            var eldest = pages.firstEntry();
            if (eldest.getValue().dirty) {
                file.seek(eldest.getKey());
                int size = (int) Math.min(PAGE_BYTES, length - eldest.getKey());
                file.write(eldest.getValue().data, 0, size);
            }
            pages.pollFirstEntry();
        }

        page = new Page();
        long available = file.length() - base;
        if (available > 0) {
            file.seek(base);
            file.readFully(page.data, 0, (int) Math.min(PAGE_BYTES, available));
        }
        pages.put(base, page);
        return page;
    }

    @Override
    public void close() throws IOException {
        // The owning store deletes the spill file, so dirty pages no longer need to reach disk.
        pages.clear();
        file.close();
    }
}
