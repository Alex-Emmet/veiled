package net.methanium.veiled.infrastructure.acoustic.geometry;

import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.archive.PackageScratch;
import net.minecraft.core.BlockPos;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.security.MessageDigest;
import java.util.Iterator;
import java.util.Objects;
import java.util.Optional;

public final class PagedAcousticFile implements AutoCloseable {
    public static final int FORMAT_VERSION = 12;
    public static final String SEMANTICS = AcousticTopologyCodec.SEMANTICS;

    private static final long MAGIC = 0x5645494c41435047L;
    private static final int DIGEST_BYTES = 32;
    private static final int ENTRY_BYTES = 3 * Integer.BYTES + Long.BYTES + Integer.BYTES + DIGEST_BYTES;
    private static final int IDENTITY_BYTES = Long.BYTES + 2 * Integer.BYTES + DIGEST_BYTES + Long.BYTES;
    private static final int ROOT_BYTES = IDENTITY_BYTES + 6 * Integer.BYTES + 2 * Long.BYTES + DIGEST_BYTES;
    private static final int NAVIGATION_REQUIRED = 1;
    private static final int MATCH_TEMPLATE_REQUIRED = 2;

    public record Descriptor(String templateId, long revision, AcousticBounds bounds, long pageCount, long nonSolidCells,
            boolean requiresNavigation, boolean requiresMatchTemplate) {
        public Descriptor {
            if (templateId.isEmpty() || revision < 0 || pageCount < 0 || nonSolidCells < pageCount
                    || Math.ceilDiv(nonSolidCells, AcousticPageKey.CELL_COUNT) > pageCount)
                throw new IllegalArgumentException("Invalid acoustic root descriptor");
            AcousticPageKey.containing(new BlockPos(bounds.minX(), bounds.minY(), bounds.minZ()));
            AcousticPageKey.containing(new BlockPos(bounds.maxX(), bounds.maxY(), bounds.maxZ()));
        }
    }

    private record Entry(AcousticPageKey key, long offset, int length, byte[] digest) {}

    private final FileChannel file;
    private final Descriptor descriptor;
    private final long dataOffset;
    private final long fileSize;

    private PagedAcousticFile(FileChannel file, Descriptor descriptor, long fileSize) {
        this.file = file;
        this.descriptor = descriptor;
        this.fileSize = fileSize;
        dataOffset = directoryOffset(descriptor.pageCount());
    }

    public Descriptor descriptor() { return descriptor; }

    public static boolean hasHeader(java.io.DataInputStream input) throws IOException {
        return input.readLong() == MAGIC && input.readInt() == FORMAT_VERSION;
    }

    public static boolean supports(int format) {
        return format == FORMAT_VERSION || format == AcousticTopologyCodec.FORMAT_VERSION;
    }

    public static void requireCapabilities(Path staging, boolean navigation, boolean matchTemplate) throws IOException {
        try (var file = FileChannel.open(staging, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            var header = readFully(file, 0, Long.BYTES + 2 * Integer.BYTES);
            if (header.getLong() != MAGIC || header.getInt() != FORMAT_VERSION) throw invalid("Unsupported staged acoustic artifact");
            int flags = header.getInt();
            int required = flags | (navigation ? NAVIGATION_REQUIRED : 0) | (matchTemplate ? MATCH_TEMPLATE_REQUIRED : 0);
            if (required == flags) return;

            writeFully(file, ByteBuffer.allocate(Integer.BYTES).putInt(required).flip(), Long.BYTES + Integer.BYTES);
        }
    }

    public static void write(Path staging, Descriptor descriptor, Iterator<AcousticTopologyPage> pages, Runnable checkpoint)
            throws IOException {
        writePages(staging, descriptor, () -> pages.hasNext() ? pages.next() : null, checkpoint);
    }

    @FunctionalInterface
    interface PageReader {
        AcousticTopologyPage next() throws IOException;
    }

    static void writePages(Path staging, Descriptor descriptor, PageReader pages, Runnable checkpoint) throws IOException {
        var file = FileChannel.open(staging, StandardOpenOption.CREATE_NEW, StandardOpenOption.WRITE);
        try (file; var scratch = PackageScratch.track(staging.toAbsolutePath().getParent())) {
            write(file, descriptor, pages, checkpoint, scratch);
        } catch (IOException | RuntimeException failure) {
            try {
                java.nio.file.Files.deleteIfExists(staging);
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            if (failure instanceof ArithmeticException)
                throw new InvalidAcousticArtifactException("Acoustic file offsets overflow", failure);
            throw failure;
        }
    }

    private static void write(FileChannel file, Descriptor descriptor, PageReader pages, Runnable checkpoint,
            PackageScratch scratch) throws IOException {
        var directoryDigest = PackageHashes.sha256Digest();
        long offset = directoryOffset(descriptor.pageCount());
        long nonSolidCells = 0;
        AcousticPageKey previous = null;
        for (long ordinal = 0; ordinal < descriptor.pageCount(); ordinal++) {
            checkpoint.run();
            var page = pages.next();
            if (page == null) throw invalid("Too few acoustic sections");
            validateKey(page.key(), previous, descriptor.bounds());
            validatePageBounds(page, descriptor.bounds());
            var payload = AcousticPageCodec.encode(page);
            var entry = ByteBuffer.allocate(ENTRY_BYTES);
            entry.putInt(page.key().x()).putInt(page.key().y()).putInt(page.key().z());
            entry.putLong(offset).putInt(payload.remaining()).put(hash(payload)).flip();
            directoryDigest.update(entry.asReadOnlyBuffer());
            int length = payload.remaining();
            scratch.requireRemaining(ENTRY_BYTES + (long) length);
            writeFully(file, entry, directoryOffset(ordinal));
            writeFully(file, payload, offset);
            scratch.wrote(ENTRY_BYTES + (long) length);
            offset = Math.addExact(offset, length);
            nonSolidCells = Math.addExact(nonSolidCells, page.nonSolidCount());
            previous = page.key();
        }
        if (pages.next() != null || nonSolidCells != descriptor.nonSolidCells()) throw invalid("Acoustic aggregate count disagrees with sections");
        checkpoint.run();
        scratch.requireRemaining(ROOT_BYTES);
        writeFully(file, encodeRoot(descriptor, directoryDigest.digest()), 0);
        scratch.wrote(ROOT_BYTES);
        file.force(true);
    }

    public static void requireEncodedIdentity(Path path, String templateId, long revision) throws IOException {
        try (var file = FileChannel.open(path, StandardOpenOption.READ)) {
            readIdentity(readFully(file, 0, IDENTITY_BYTES), templateId, revision);
        }
    }

    private static int readIdentity(ByteBuffer root, String templateId, long revision) throws IOException {
        if (root.getLong() != MAGIC || root.getInt() != FORMAT_VERSION) throw invalid("Unsupported paged acoustic artifact");
        int flags = root.getInt();
        if ((flags & ~(NAVIGATION_REQUIRED | MATCH_TEMPLATE_REQUIRED)) != 0) throw invalid("Unknown acoustic publication flags");
        var identity = new byte[DIGEST_BYTES];
        root.get(identity);
        if (!MessageDigest.isEqual(identity, templateDigest(templateId)) || root.getLong() != revision)
            throw invalid("Acoustic artifact identity differs from its revision");
        return flags;
    }

    public static PagedAcousticFile open(Path path, String templateId, long revision, Runnable checkpoint) throws IOException {
        var file = FileChannel.open(path, StandardOpenOption.READ);
        try {
            checkpoint.run();
            var root = readFully(file, 0, ROOT_BYTES);
            int flags = readIdentity(root, templateId, revision);
            var bounds = new AcousticBounds(root.getInt(), root.getInt(), root.getInt(), root.getInt(), root.getInt(), root.getInt());
            var descriptor = new Descriptor(templateId, revision, bounds, root.getLong(), root.getLong(),
                (flags & NAVIGATION_REQUIRED) != 0, (flags & MATCH_TEMPLATE_REQUIRED) != 0);
            var digest = new byte[DIGEST_BYTES];
            root.get(digest);
            var source = new PagedAcousticFile(file, descriptor, file.size());
            source.validateDirectory(digest, checkpoint);
            return source;
        } catch (IOException | RuntimeException failure) {
            try {
                file.close();
            } catch (IOException cleanup) {
                failure.addSuppressed(cleanup);
            }
            if (failure instanceof IllegalArgumentException || failure instanceof ArithmeticException)
                throw new InvalidAcousticArtifactException("Invalid paged acoustic root", failure);
            throw failure;
        }
    }

    public void validateTopology(Path scratchDirectory, Runnable checkpoint) throws IOException {
        AcousticPageValidation.validate(this, scratchDirectory, checkpoint);
    }

    public Optional<AcousticTopologyPage> readPage(AcousticPageKey key) throws IOException {
        long ordinal = findPage(key);
        return ordinal < 0 ? Optional.empty() : Optional.of(readPage(ordinal));
    }

    java.util.List<PortalDescriptor> readChunkPortals(int x, int z) throws IOException {
        long low = 0;
        long high = descriptor.pageCount();
        while (low < high) {
            long middle = low + (high - low) / 2;
            if (compareChunk(entryAt(middle).key(), x, z) < 0) low = middle + 1;
            else high = middle;
        }

        var portals = new java.util.ArrayList<PortalDescriptor>();
        for (long ordinal = low; ordinal < descriptor.pageCount(); ordinal++) {
            if (compareChunk(entryAt(ordinal).key(), x, z) != 0) break;
            readPage(ordinal).forEachPortal(portals::add);
        }
        return java.util.List.copyOf(portals);
    }

    private static int compareChunk(AcousticPageKey key, int x, int z) {
        int order = Integer.compare(key.x(), x);
        return order == 0 ? Integer.compare(key.z(), z) : order;
    }

    long findPage(AcousticPageKey key) throws IOException {
        return AcousticPageKey.findOrdinal(descriptor.pageCount(), ordinal -> entryAt(ordinal).key().compareTo(key));
    }

    public AcousticTopologyPage readPage(long ordinal) throws IOException {
        if (ordinal < 0 || ordinal >= descriptor.pageCount()) throw new IllegalArgumentException("Invalid acoustic page ordinal");
        var entry = entryAt(ordinal);
        var payload = readFully(file, entry.offset(), entry.length());
        if (!MessageDigest.isEqual(entry.digest(), hash(payload))) throw invalid("Acoustic section digest differs at " + entry.key());
        var page = AcousticPageCodec.decode(entry.key(), payload);
        validatePageBounds(page, descriptor.bounds());
        return page;
    }

    private Entry entryAt(long ordinal) throws IOException {
        var entry = decodeEntry(readFully(file, directoryOffset(ordinal), ENTRY_BYTES));
        if (entry.offset() < dataOffset || entry.offset() > fileSize - entry.length())
            throw invalid("Invalid acoustic section offset");
        return entry;
    }

    private void validateDirectory(byte[] expectedDigest, Runnable checkpoint) throws IOException {
        if (dataOffset > fileSize || descriptor.pageCount() > (fileSize - dataOffset) / AcousticPageCodec.MIN_BYTES)
            throw invalid("Truncated acoustic directory or payload");
        var digest = PackageHashes.sha256Digest();
        AcousticPageKey previous = null;
        long expectedOffset = dataOffset;
        for (long ordinal = 0; ordinal < descriptor.pageCount(); ordinal++) {
            checkpoint.run();
            var bytes = readFully(file, directoryOffset(ordinal), ENTRY_BYTES);
            digest.update(bytes.asReadOnlyBuffer());
            var entry = decodeEntry(bytes);
            validateKey(entry.key(), previous, descriptor.bounds());
            if (entry.offset() != expectedOffset || entry.offset() > fileSize - entry.length())
                throw invalid("Invalid acoustic payload range");
            expectedOffset = Math.addExact(expectedOffset, entry.length());
            previous = entry.key();
        }
        if (expectedOffset != fileSize || !MessageDigest.isEqual(expectedDigest, digest.digest()))
            throw invalid("Acoustic directory integrity check failed");
    }

    private static Entry decodeEntry(ByteBuffer entry) throws InvalidAcousticArtifactException {
        var key = new AcousticPageKey(entry.getInt(), entry.getInt(), entry.getInt());
        long offset = entry.getLong();
        int length = entry.getInt();
        if (length < AcousticPageCodec.MIN_BYTES || length > AcousticPageCodec.MAX_BYTES)
            throw invalid("Invalid acoustic section length");
        var digest = new byte[DIGEST_BYTES];
        entry.get(digest);
        return new Entry(key, offset, length, digest);
    }

    private static void validateKey(AcousticPageKey key, AcousticPageKey previous, AcousticBounds bounds)
            throws InvalidAcousticArtifactException {
        if (!key.intersects(bounds) || previous != null && previous.compareTo(key) >= 0)
            throw invalid("Acoustic sections must be unique, ordered and within the root bounds");
    }

    private static void validatePageBounds(AcousticTopologyPage page, AcousticBounds bounds) throws InvalidAcousticArtifactException {
        for (int index = 0; index < AcousticPageKey.CELL_COUNT; index++) {
            if (page.typeAt(index) == AcousticCellType.SOLID) continue;
            var pos = page.key().position(index);
            if (!bounds.contains(pos.getX(), pos.getY(), pos.getZ()))
                throw invalid("Acoustic section contains geometry outside the root bounds");
        }
    }

    private static ByteBuffer encodeRoot(Descriptor descriptor, byte[] directoryDigest) {
        var bounds = descriptor.bounds();
        int flags = (descriptor.requiresNavigation() ? NAVIGATION_REQUIRED : 0)
            | (descriptor.requiresMatchTemplate() ? MATCH_TEMPLATE_REQUIRED : 0);
        return ByteBuffer.allocate(ROOT_BYTES).putLong(MAGIC).putInt(FORMAT_VERSION).putInt(flags)
            .put(templateDigest(descriptor.templateId())).putLong(descriptor.revision())
            .putInt(bounds.minX()).putInt(bounds.maxX()).putInt(bounds.minY()).putInt(bounds.maxY()).putInt(bounds.minZ()).putInt(bounds.maxZ())
            .putLong(descriptor.pageCount()).putLong(descriptor.nonSolidCells()).put(directoryDigest).flip();
    }

    private static long directoryOffset(long ordinal) {
        return Math.addExact(ROOT_BYTES, Math.multiplyExact(ordinal, ENTRY_BYTES));
    }

    private static byte[] templateDigest(String templateId) {
        return PackageHashes.sha256Digest().digest(Objects.requireNonNull(templateId).getBytes(java.nio.charset.StandardCharsets.UTF_8));
    }

    private static byte[] hash(ByteBuffer bytes) {
        var digest = PackageHashes.sha256Digest();
        digest.update(bytes.asReadOnlyBuffer());
        return digest.digest();
    }

    static ByteBuffer readFully(FileChannel file, long offset, int length) throws IOException {
        var buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining()) {
            if (file.read(buffer, offset + buffer.position()) < 0) throw invalid("Truncated acoustic data");
        }
        return buffer.flip();
    }

    static void writeFully(FileChannel file, ByteBuffer bytes, long offset) throws IOException {
        int start = bytes.position();
        while (bytes.hasRemaining()) file.write(bytes, offset + (bytes.position() - start));
    }

    static InvalidAcousticArtifactException invalid(String message) {
        return new InvalidAcousticArtifactException(message);
    }

    @Override
    public void close() throws IOException {
        file.close();
    }
}
