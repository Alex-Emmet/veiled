package net.methanium.veiled.infrastructure.navigation.page;

import java.io.BufferedInputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.nio.ByteBuffer;
import java.nio.channels.FileChannel;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.StandardOpenOption;
import java.util.HexFormat;
import java.util.List;
import java.util.Objects;
import net.methanium.veiled.infrastructure.navigation.graph.NavigationGraph;
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.position.PositionRegion;

public final class PagedNavigationFile implements AutoCloseable {
    public static final int HISTORICAL_FORMAT = 4;
    public static final int FORMAT_VERSION = 5;
    private static final int MAGIC = 0x564e5047;
    private static final String MOVEMENT_PROFILE_HASH = NavigationBytes.contentHash(
        NavigationGraph.STANDARD_PLAYER.getBytes(java.nio.charset.StandardCharsets.UTF_8), () -> {});
    public static final int HEADER_BYTES = 4 * 2 + 8 * 7 + 4 + 32 * 2;
    // Format 5 retains the physical section offsets and adds a root footer to the transmitted header.
    public static final int CURRENT_HEADER_BYTES = HEADER_BYTES + PathAssetDirectory.ROOT_BYTES;
    public static final int MAX_PATH_TRANSFER_BYTES = PathAssetDirectory.MAX_TRANSFER_BYTES;
    private static final int MAX_DIRECTORY_DEPTH = 63;
    public static final int MAX_TRANSFER_BYTES = NavigationPageCodec.MAX_BYTES
        + MAX_DIRECTORY_DEPTH * (1 + NavigationPageDirectory.BRANCH_BYTES) + 1;

    public record Totals(long pages, long nodes, long edges) {
        public Totals {
            if (pages < 0 || nodes < pages || edges < 0 || (pages == 0 && (nodes != 0 || edges != 0)))
                throw new IllegalArgumentException("Invalid navigation page totals");
        }
    }
    public record ReceivedPage(NavigationPage page, NavigationPageId successor) {}

    private record Root(long revision, long length, long dataEnd, Totals totals, NavigationPageDirectory.Reference directory) {}

    private final FileChannel file;
    private final Root root;
    private final NavigationArtifactIdentity identity;
    private final byte[] header;
    private final PathAssetDirectory.Root paths;

    private PagedNavigationFile(FileChannel file, Root root, NavigationArtifactIdentity identity, byte[] header,
            PathAssetDirectory.Root paths) {
        this.file = file;
        this.root = root;
        this.identity = identity;
        this.header = header;
        this.paths = paths;
    }

    public long revision() { return root.revision(); }
    public Totals totals() { return root.totals(); }
    public NavigationArtifactIdentity identity() { return identity; }
    public byte[] header() { return header.clone(); }

    public void validate(List<PositionRegion> destinations, Runnable checkpoint) throws IOException {
        validate(destinations, Path.of(System.getProperty("java.io.tmpdir")), checkpoint);
    }

    public void validate(List<PositionRegion> destinations, Path scratchDirectory, Runnable checkpoint) throws IOException {
        new PagedNavigationValidation(this, checkpoint).verify(destinations, scratchDirectory);
    }

    public static void write(Path target, long revision, Iterable<NavigationPage> pages,
            List<PositionRegion> destinations, Runnable checkpoint) throws IOException {
        if (revision < 0) throw new IllegalArgumentException("Invalid navigation revision");
        Path parent = Objects.requireNonNull(target.toAbsolutePath().getParent());
        DurableFiles.createDirectories(parent);
        Path staging = Files.createTempFile(parent, "navigation-", ".tmp");
        try {
            writeStaging(staging, revision, pages, checkpoint);
            try (var verified = open(staging, checkpoint)) {
                new PagedNavigationValidation(verified, checkpoint).verify(destinations, parent);
            }
            checkpoint.run();
            DurableFiles.replace(staging, target);
        } finally {
            Files.deleteIfExists(staging);
        }
    }

    private static void writeStaging(Path staging, long revision, Iterable<NavigationPage> pages, Runnable checkpoint) throws IOException {
        Path descriptors = Files.createTempFile(staging.getParent(), "navigation-directory-", ".tmp");
        try (var file = FileChannel.open(staging, StandardOpenOption.WRITE)) {
            file.position(HEADER_BYTES);
            Totals totals = writePages(file, descriptors, pages, checkpoint);
            long dataEnd = file.position();
            var input = new DataInputStream(new BufferedInputStream(Files.newInputStream(descriptors)));
            NavigationPageDirectory.Reference directory;
            try (input) {
                directory = NavigationPageDirectory.build(file, input, totals.pages(), checkpoint);
            }
            long length = file.position();
            var header = encodeRoot(new Root(revision, length, dataEnd, totals, directory));
            file.position(0);
            writeFully(file, header);
        } finally {
            Files.deleteIfExists(descriptors);
        }
    }

    private static Totals writePages(FileChannel file, Path descriptors, Iterable<NavigationPage> pages,
            Runnable checkpoint) throws IOException {
        long count = 0, nodes = 0, edges = 0, previousId = -1;
        var descriptorBuffer = ByteBuffer.allocate(NavigationPageDirectory.DESCRIPTOR_BYTES);
        try (var output = FileChannel.open(descriptors, StandardOpenOption.WRITE)) {
            for (var page : pages) {
                checkpoint.run();
                long id = page.id().value();
                if (id <= previousId) throw new IllegalArgumentException("Navigation pages must be in ID order");
                previousId = id;
                var bytes = NavigationPageCodec.encode(page, checkpoint);
                int pageEdges = page.edgeCount();
                var descriptor = new NavigationPageDirectory.Descriptor(page.id(), file.position(), bytes.length,
                    page.nodes().size(), pageEdges, NavigationBytes.contentHash(bytes, checkpoint));
                writeFully(file, ByteBuffer.wrap(bytes));

                descriptorBuffer.clear();
                NavigationPageDirectory.writeDescriptor(descriptorBuffer, descriptor);
                writeFully(output, descriptorBuffer.flip());
                count = Math.incrementExact(count);
                nodes = Math.addExact(nodes, page.nodes().size());
                edges = Math.addExact(edges, pageEdges);
            }
        }
        return new Totals(count, nodes, edges);
    }

    private static ByteBuffer encodeRoot(Root root) {
        var header = ByteBuffer.allocate(HEADER_BYTES);
        header.putInt(MAGIC).putInt(HISTORICAL_FORMAT).putLong(root.revision()).putLong(root.length()).putLong(root.dataEnd())
            .putLong(root.totals().pages()).putLong(root.totals().nodes()).putLong(root.totals().edges())
            .put(HexFormat.of().parseHex(MOVEMENT_PROFILE_HASH));
        if (root.directory() != null) NavigationPageDirectory.writeReference(header, root.directory());
        return header.position(0);
    }

    public static PagedNavigationFile open(Path path, Runnable checkpoint) throws IOException {
        var file = FileChannel.open(path, StandardOpenOption.READ, LinkOption.NOFOLLOW_LINKS);
        try {
            return open(file, checkpoint);
        } catch (IOException | RuntimeException | Error failure) {
            net.methanium.veiled.infrastructure.lifecycle.ResourceCleanup.closeAfterFailure(file, failure);
            throw failure;
        }
    }

    public static PagedNavigationFile open(FileChannel file, Runnable checkpoint) throws IOException {
        byte[] header = readFully(file, 0, HEADER_BYTES, checkpoint);
        int version = version(header);
        long length = file.size();
        long physicalLength = physicalLength(header);
        PathAssetDirectory.Root paths = null;
        if (version == FORMAT_VERSION) {
            if (physicalLength < HEADER_BYTES || physicalLength > length - PathAssetDirectory.ROOT_BYTES)
                throw new InvalidNavigationArtifactException("Invalid physical navigation sector length");
            byte[] extension = readFully(file, length - PathAssetDirectory.ROOT_BYTES, PathAssetDirectory.ROOT_BYTES, checkpoint);
            paths = PathAssetDirectory.decodeRoot(ByteBuffer.wrap(extension), physicalLength, length);
            header = java.util.Arrays.copyOf(header, CURRENT_HEADER_BYTES);
            System.arraycopy(extension, 0, header, HEADER_BYTES, extension.length);
        }
        var root = decodeRoot(ByteBuffer.wrap(header, 0, HEADER_BYTES), paths == null ? length : physicalLength);
        var identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, checkpoint), version,
            NavigationGraph.STANDARD_PLAYER);
        return new PagedNavigationFile(file, root, identity, header, paths);
    }

    public static boolean supports(int format) { return format == HISTORICAL_FORMAT || format == FORMAT_VERSION; }

    public static int detectFormat(InputStream input) throws IOException {
        var header = new DataInputStream(input);
        if (header.readInt() != MAGIC) return 0;
        int format = header.readInt();
        return supports(format) ? format : 0;
    }

    public static boolean hasHeader(InputStream input) throws IOException { return detectFormat(input) != 0; }

    public static int version(byte[] header) throws IOException {
        return validateVersion(ByteBuffer.wrap(header));
    }

    private static int validateVersion(ByteBuffer input) throws IOException {
        if (input.remaining() < 8 || input.getInt() != MAGIC)
            throw new InvalidNavigationArtifactException("Invalid paged navigation magic");
        int version = input.getInt();
        if (!supports(version)) throw new InvalidNavigationArtifactException("Unsupported paged navigation format");
        return version;
    }

    private static long physicalLength(byte[] header) {
        return ByteBuffer.wrap(header).getLong(Integer.BYTES * 2 + Long.BYTES);
    }

    @FunctionalInterface
    public interface PathProducer {
        List<ValidationIssue> compile(PathNetworkCompiler.Output output) throws IOException;
    }

    public static List<ValidationIssue> sealPaths(Path artifact, PathNetworkDefinition source, PathProducer producer,
            Runnable checkpoint) throws IOException {
        try (var file = FileChannel.open(artifact, StandardOpenOption.READ, StandardOpenOption.WRITE)) {
            byte[] header = readFully(file, 0, HEADER_BYTES, checkpoint);
            if (version(header) != HISTORICAL_FORMAT || file.size() != physicalLength(header))
                throw new InvalidNavigationArtifactException("Invalid physical section for authored navigation");
            file.position(file.size());
            var writer = new PathAssetDirectory.Writer(file, checkpoint);
            List<ValidationIssue> issues = producer.compile(writer);
            writer.finish(source);
            checkpoint.run();
            file.position(Integer.BYTES);
            writeFully(file, ByteBuffer.allocate(Integer.BYTES).putInt(FORMAT_VERSION).flip());
            file.force(true);
            return issues;
        }
    }

    public void validatePaths(NavigationValidationInput input,
            Runnable checkpoint) throws IOException {
        if (paths == null) {
            if (input.hasPaths()) throw new InvalidNavigationArtifactException("Navigation artifact predates authored paths");
            return;
        }
        if (!paths.pathDigest().equals(input.pathDigest()))
            throw new InvalidNavigationArtifactException("Navigation source path definition mismatch");
        if (paths.count() != 0)
            new PathArtifactValidation(this, new PathAssetDirectory.Reader(file, paths, root.length(), checkpoint), checkpoint)
                .verify(input);
    }

    public boolean hasPathCatalogue() { return paths != null && paths.count() != 0; }

    public byte[] transferPath(PathAssetKey key, Runnable checkpoint)
            throws IOException {
        if (paths == null) throw new InvalidNavigationArtifactException("No authored navigation section");
        return PathAssetDirectory.transfer(file, paths, root.length(), key, checkpoint);
    }

    public static boolean hasPaths(byte[] header) throws IOException {
        var root = remotePaths(header);
        return root != null && root.count() != 0;
    }

    public static PathCatalogue receiveCatalogue(byte[] header, byte[] transfer,
            Runnable checkpoint) throws IOException {
        return PathAssetCodec.decodeCatalogue(receivePath(header,
            new PathAssetKey.Catalogue(), transfer, checkpoint), checkpoint);
    }

    public static List<CompiledPathPiece> receiveChunk(byte[] header,
            PathAssetKey key, byte[] transfer, Runnable checkpoint) throws IOException {
        if (key instanceof PathAssetKey.Catalogue)
            throw new InvalidNavigationArtifactException("Wrong authored asset kind");
        return PathAssetCodec.decodeChunk(receivePath(header, key, transfer, checkpoint), checkpoint);
    }

    private static byte[] receivePath(byte[] header, PathAssetKey key,
            byte[] transfer, Runnable checkpoint) throws IOException {
        var paths = remotePaths(header);
        if (paths == null) throw new InvalidNavigationArtifactException("No authored navigation root");
        return PathAssetDirectory.receive(paths, physicalLength(header), key, transfer, checkpoint);
    }

    private static PathAssetDirectory.Root remotePaths(byte[] header) throws IOException {
        int version = version(header);
        if (header.length != (version == FORMAT_VERSION ? CURRENT_HEADER_BYTES : HEADER_BYTES))
            throw new InvalidNavigationArtifactException("Invalid navigation root length");
        if (version == HISTORICAL_FORMAT) return null;
        var extension = ByteBuffer.wrap(header, HEADER_BYTES, PathAssetDirectory.ROOT_BYTES);
        return PathAssetDirectory.decodeRoot(extension, physicalLength(header), extension.getLong(HEADER_BYTES));
    }

    private static Root decodeRoot(ByteBuffer input, long length) throws IOException {
        validateVersion(input);
        long revision = input.getLong();
        long declaredLength = input.getLong(), dataEnd = input.getLong();
        try {
            var totals = new Totals(input.getLong(), input.getLong(), input.getLong());
            byte[] profile = new byte[32];
            input.get(profile);
            if (!MOVEMENT_PROFILE_HASH.equals(HexFormat.of().formatHex(profile)))
                throw new InvalidNavigationArtifactException("Unsupported navigation movement profile");
            if (revision < 0 || declaredLength != length || dataEnd < HEADER_BYTES || dataEnd > length)
                throw new InvalidNavigationArtifactException("Invalid paged navigation root");
            if (totals.pages() == 0) {
                if (length != HEADER_BYTES) throw new InvalidNavigationArtifactException("Trailing empty navigation data");
                while (input.hasRemaining()) if (input.get() != 0) throw new InvalidNavigationArtifactException("Invalid empty navigation directory");
                return new Root(revision, length, dataEnd, totals, null);
            }
            var directory = NavigationPageDirectory.readReference(input);
            if (directory.offset() < dataEnd || directory.offset() > length || directory.length() != length - directory.offset())
                throw new InvalidNavigationArtifactException("Invalid navigation directory root location");
            return new Root(revision, length, dataEnd, totals, directory);
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid paged navigation root", failure);
        }
    }

    public NavigationPage page(NavigationPageId id, Runnable checkpoint) throws IOException {
        var descriptor = descriptor(id, checkpoint);
        return descriptor == null ? null : decode(descriptor, checkpoint);
    }

    public byte[] transfer(NavigationPageId id, Runnable checkpoint) throws IOException {
        var proof = new java.util.ArrayList<byte[]>();
        var result = seek(id, proof, checkpoint);
        var page = result != null && id.equals(result.id()) ? result : null;

        var buffer = new ByteArrayOutputStream();
        try (var output = new DataOutputStream(buffer)) {
            output.writeByte(proof.size());
            for (var record : proof) output.write(record);
            if (page != null) output.write(pageBytes(page, checkpoint));
        }
        return buffer.toByteArray();
    }

    public static long revision(byte[] header) throws IOException {
        return remoteRoot(header).revision();
    }

    private static Root remoteRoot(byte[] header) throws IOException {
        remotePaths(header);
        return decodeRoot(ByteBuffer.wrap(header, 0, HEADER_BYTES), physicalLength(header));
    }

    public static ReceivedPage receive(byte[] header, NavigationPageId id, byte[] transfer, Runnable checkpoint) throws IOException {
        var remoteRoot = remoteRoot(header);
        if (transfer.length == 0 || transfer.length > MAX_TRANSFER_BYTES)
            throw new InvalidNavigationArtifactException("Invalid navigation page transfer length");

        try (var input = new DataInputStream(new ByteArrayInputStream(transfer))) {
            int count = input.readUnsignedByte();
            var search = new DirectorySeek(remoteRoot, id);
            if (count > MAX_DIRECTORY_DEPTH || search.pending() != (count > 0))
                throw new InvalidNavigationArtifactException("Invalid navigation directory proof length");

            for (int level = 0; level < count; level++) {
                if (!search.pending()) throw new InvalidNavigationArtifactException("Navigation proof trails its leaf");
                var reference = search.reference();
                checkDirectoryRange(reference, search.ceiling, remoteRoot.dataEnd());
                search.accept(input.readNBytes(reference.length()), checkpoint);
            }
            if (search.pending()) throw new InvalidNavigationArtifactException("Navigation proof is missing its leaf");
            var descriptor = search.leaf;
            if (descriptor == null || !id.equals(descriptor.id())) {
                if (input.read() != -1) throw new InvalidNavigationArtifactException("Unexpected data after a missing navigation page");
                var successor = descriptor != null && descriptor.id().compareTo(id) > 0 ? descriptor.id() : null;
                return new ReceivedPage(null, successor);
            }

            checkPageRange(descriptor, remoteRoot.dataEnd());
            if (input.available() != descriptor.encodedBytes()) throw new InvalidNavigationArtifactException("Navigation page transfer is truncated or trailing");
            return new ReceivedPage(NavigationPageCodec.decode(input.readAllBytes(), descriptor, checkpoint), null);
        }
    }

    NavigationPageDirectory.Descriptor descriptor(NavigationPageId id, Runnable checkpoint) throws IOException {
        var found = seek(id, null, checkpoint);
        return found != null && found.id().equals(id) ? found : null;
    }

    private NavigationPageDirectory.Descriptor seek(NavigationPageId id, List<byte[]> proof, Runnable checkpoint) throws IOException {
        var search = new DirectorySeek(root, id);
        for (int depth = 0; search.pending(); depth++) {
            if (depth >= MAX_DIRECTORY_DEPTH) throw new InvalidNavigationArtifactException("Invalid navigation directory depth");
            var record = directoryBytes(search.reference(), search.ceiling, checkpoint);
            if (proof != null) proof.add(record);
            search.accept(record, checkpoint);
        }
        return search.leaf;
    }

    private static final class DirectorySeek {
        private final NavigationPageId id;
        private NavigationPageDirectory.Reference reference;
        private NavigationPageDirectory.Descriptor leaf;
        private long ceiling;

        DirectorySeek(Root root, NavigationPageId id) {
            this.id = id;
            reference = root.directory();
            ceiling = root.length();
        }

        boolean pending() { return reference != null; }
        NavigationPageDirectory.Reference reference() { return reference; }

        void accept(byte[] record, Runnable checkpoint) throws IOException {
            switch (NavigationPageDirectory.decode(record, reference, checkpoint)) {
                case NavigationPageDirectory.Leaf(var descriptor) -> {
                    leaf = descriptor;
                    reference = null;
                }
                case NavigationPageDirectory.Branch(var split, var lower, var upper) -> {
                    ceiling = reference.offset();
                    reference = id.compareTo(split) <= 0 ? lower : upper;
                }
            }
        }
    }

    NavigationPageDirectory.Reference directoryRoot() { return root.directory(); }
    long dataEnd() { return root.dataEnd(); }
    long fileLength() { return root.length(); }

    NavigationPageDirectory.Entry directoryEntry(NavigationPageDirectory.Reference reference, long ceiling, Runnable checkpoint) throws IOException {
        return NavigationPageDirectory.decode(directoryBytes(reference, ceiling, checkpoint), reference, checkpoint);
    }

    private byte[] directoryBytes(NavigationPageDirectory.Reference reference, long ceiling, Runnable checkpoint) throws IOException {
        checkDirectoryRange(reference, ceiling, root.dataEnd());
        return readFully(file, reference.offset(), reference.length(), checkpoint);
    }

    private static void checkDirectoryRange(NavigationPageDirectory.Reference reference, long ceiling, long dataEnd)
            throws InvalidNavigationArtifactException {
        if (reference.offset() < dataEnd || reference.offset() > ceiling || reference.length() > ceiling - reference.offset())
            throw new InvalidNavigationArtifactException("Navigation directory reference outside its artifact");
    }

    NavigationPage decode(NavigationPageDirectory.Descriptor descriptor, Runnable checkpoint) throws IOException {
        return NavigationPageCodec.decode(pageBytes(descriptor, checkpoint), descriptor, checkpoint);
    }

    private byte[] pageBytes(NavigationPageDirectory.Descriptor descriptor, Runnable checkpoint) throws IOException {
        checkPageRange(descriptor, root.dataEnd());
        return readFully(file, descriptor.offset(), descriptor.encodedBytes(), checkpoint);
    }

    private static void checkPageRange(NavigationPageDirectory.Descriptor descriptor, long dataEnd) throws InvalidNavigationArtifactException {
        if (descriptor.offset() > dataEnd || descriptor.encodedBytes() > dataEnd - descriptor.offset())
            throw new InvalidNavigationArtifactException("Navigation page outside its data region");
    }

    static void writeFully(FileChannel file, ByteBuffer data) throws IOException {
        while (data.hasRemaining()) file.write(data);
    }

    static byte[] readFully(FileChannel file, long offset, int length, Runnable checkpoint) throws IOException {
        var data = ByteBuffer.allocate(length);
        while (data.hasRemaining()) {
            checkpoint.run();
            data.limit(data.position() + Math.min(data.remaining(), 65536));
            if (file.read(data, Math.addExact(offset, data.position())) < 0)
                throw new EOFException("Truncated navigation file");
            data.limit(length);
        }
        return data.array();
    }

    @Override public void close() throws IOException { file.close(); }
}
