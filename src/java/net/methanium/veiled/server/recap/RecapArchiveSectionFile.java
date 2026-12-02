package net.methanium.veiled.server.recap;

import java.io.BufferedOutputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.DigestOutputStream;
import java.security.MessageDigest;
import java.util.Arrays;
import java.util.HexFormat;
import java.util.List;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.network.recap.RecapArchiveRecords;

final class RecapArchiveSectionFile {
    static final int PAGE_BYTES = 24 * 1024;
    private static final int HASH_BYTES = 32;
    private static final int INDEX_ENTRY_BYTES = Long.BYTES * 3 + Integer.BYTES + Byte.BYTES + HASH_BYTES;

    record Descriptor(long rows, long pages, long bytes, String indexHash) {
        Descriptor {
            if (rows < 0 || pages < rows || bytes < pages || rows == 0 && pages != 0
                    || indexHash == null || !indexHash.matches("[0-9a-f]{64}")) {
                throw new IllegalArgumentException("Invalid recap section descriptor");
            }
        }

        long indexBytes() {
            return Math.multiplyExact(pages, INDEX_ENTRY_BYTES);
        }
    }

    record Page(long row, long part, boolean lastPart, byte[] bytes, String hash) {}

    @FunctionalInterface
    interface Index {
        void row(String identity, List<Long> evidence, long row, long firstPage, long endPage) throws IOException;
    }

    @FunctionalInterface
    interface Records { void write(Writer writer) throws IOException; }

    private RecapArchiveSectionFile() {}

    static Descriptor write(Path directory, String section, Records records, Index lookup) throws IOException {
        Path data = dataPath(directory, section);
        Path index = indexPath(directory, section);
        Descriptor descriptor;
        var digest = PackageHashes.sha256Digest();
        try (var dataOut = new BufferedOutputStream(Files.newOutputStream(data));
                var indexOut = new DataOutputStream(new DigestOutputStream(
                    new BufferedOutputStream(Files.newOutputStream(index)), digest))) {
            var writer = new Writer(dataOut, indexOut, lookup);
            records.write(writer);
            descriptor = new Descriptor(writer.rows, writer.pages, writer.bytes, HexFormat.of().formatHex(digest.digest()));
        }
        DurableFiles.forceFile(data);
        DurableFiles.forceFile(index);
        return descriptor;
    }

    static void verifyIndex(Path directory, String section, Descriptor descriptor) throws IOException {
        Path index = indexPath(directory, section);
        if (Files.size(index) != descriptor.indexBytes() || Files.size(dataPath(directory, section)) != descriptor.bytes()
                || !hash(index).equals(descriptor.indexHash())) {
            throw new IOException("Recap section index or file size mismatch for " + section);
        }
    }

    static Page read(Path directory, String section, Descriptor descriptor, long page) throws IOException {
        if (page < 0 || page >= descriptor.pages()) throw new IllegalArgumentException("Invalid recap page ordinal");
        try (var index = FileChannel.open(indexPath(directory, section));
                var data = FileChannel.open(dataPath(directory, section))) {
            var entry = ByteBuffer.allocate(INDEX_ENTRY_BYTES);
            readFully(index, entry, Math.multiplyExact(page, INDEX_ENTRY_BYTES));
            long offset = entry.getLong();
            int count = entry.getInt();
            long row = entry.getLong(), part = entry.getLong();
            int completion = entry.get();
            var hash = new byte[HASH_BYTES];
            entry.get(hash);
            if (offset < 0 || count <= 0 || count > PAGE_BYTES || offset > descriptor.bytes() - count
                    || row < 0 || row >= descriptor.rows() || part < 0 || completion < 0 || completion > 1) {
                throw new IOException("Invalid recap page index entry");
            }
            var body = ByteBuffer.allocate(count);
            readFully(data, body, offset);
            if (!Arrays.equals(hash, PackageHashes.sha256Digest().digest(body.array()))) throw new IOException("Recap page hash mismatch");
            return new Page(row, part, completion == 1, body.array(), HexFormat.of().formatHex(hash));
        }
    }

    static String dataHash(Path directory, String section) throws IOException {
        return hash(dataPath(directory, section));
    }

    static String hash(Path file) throws IOException {
        return PackageHashes.sha256(file);
    }

    static void readFully(FileChannel file, ByteBuffer buffer, long position) throws IOException {
        while (buffer.hasRemaining()) {
            int count = file.read(buffer, position);
            if (count <= 0) throw new EOFException("Truncated recap file");
            position += count;
        }
        buffer.flip();
    }

    private static Path dataPath(Path directory, String section) {
        return directory.resolve(section + ".rows");
    }

    private static Path indexPath(Path directory, String section) {
        return directory.resolve(section + ".index");
    }

    static final class Writer extends OutputStream implements RecapArchiveRecords.RecordSink {
        private final OutputStream data;
        private final DataOutputStream index;
        private final Index lookup;
        private final MessageDigest digest = PackageHashes.sha256Digest();
        private final DataOutputStream recordOut = new DataOutputStream(this);
        private final byte[] buffer = new byte[PAGE_BYTES];
        private long rows, pages, bytes, part;
        private int size;

        Writer(OutputStream data, DataOutputStream index, Index lookup) {
            this.data = data;
            this.index = index;
            this.lookup = lookup;
        }

        @Override
        public void write(RecapArchiveRecords.RecordWriter record) throws IOException {
            write(null, record);
        }

        @Override
        public void write(String identity, RecapArchiveRecords.RecordWriter record) throws IOException {
            write(identity, List.of(), record);
        }

        @Override
        public void write(String identity, List<Long> evidence, RecapArchiveRecords.RecordWriter record) throws IOException {
            long firstPage = pages;
            record.write(recordOut);
            if (size == 0) throw new IOException("Empty recap section record");
            page(true);
            lookup.row(identity, evidence, rows, firstPage, pages);
            rows = Math.incrementExact(rows);
            part = 0;
        }

        @Override
        public void write(int value) throws IOException {
            if (size == buffer.length) page(false);
            buffer[size++] = (byte) value;
        }

        @Override
        public void write(byte[] source, int offset, int count) throws IOException {
            java.util.Objects.checkFromIndexSize(offset, count, source.length);
            while (count > 0) {
                if (size == buffer.length) page(false);
                int available = Math.min(count, buffer.length - size);
                System.arraycopy(source, offset, buffer, size, available);
                size += available;
                offset += available;
                count -= available;
            }
        }

        private void page(boolean last) throws IOException {
            digest.update(buffer, 0, size);
            index.writeLong(bytes);
            index.writeInt(size);
            index.writeLong(rows);
            index.writeLong(part);
            index.writeBoolean(last);
            index.write(digest.digest());
            data.write(buffer, 0, size);
            bytes = Math.addExact(bytes, size);
            pages = Math.incrementExact(pages);
            part = Math.incrementExact(part);
            size = 0;
        }
    }
}
