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
import net.methanium.veiled.infrastructure.navigation.storage.InvalidNavigationArtifactException;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationBytes;
import net.methanium.veiled.infrastructure.navigation.compilation.PathNetworkCompiler;
import net.methanium.veiled.map.validation.ValidationIssue;
import net.methanium.veiled.infrastructure.navigation.path.CompiledPathPiece;
import net.methanium.veiled.infrastructure.navigation.path.PathAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.PathCatalogue;
import net.methanium.veiled.infrastructure.navigation.path.RoadAssetKey;
import net.methanium.veiled.infrastructure.navigation.path.RoadIndex;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationValidationInput;
import net.methanium.veiled.infrastructure.navigation.geometry.NavigationMovementProfile;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;
import net.methanium.veiled.infrastructure.world.storage.DurableFiles;
import net.methanium.veiled.map.model.MapDefinition;
import net.methanium.veiled.map.model.position.PositionRegion;
import net.methanium.veiled.map.persistence.PathSourceRepository.View;

public final class PagedNavigationFile implements AutoCloseable {
    public static final int HISTORICAL_FORMAT = 4;
    public static final int STRAIGHT_PATH_FORMAT = 5;
    public static final int ROUTED_OVERLAY_FORMAT = 7;
    public static final int SHARDED_ROUTED_FORMAT = 8;
    public static final int STABLE_DESTINATION_FORMAT = 9;
    public static final int DESTINATION_HINTS_FORMAT = 10;
    public static final int ROUTING_HIERARCHY_FORMAT = 11;
    public static final int CROSSING_HIERARCHY_FORMAT = 12;
    public static final int FORMAT_VERSION = MapCompatibility.SPARSE_JUMP_NAVIGATION_FORMAT;
    public static final int CORRIDOR_PROOF_FORMAT = MapCompatibility.CORRIDOR_PROOF_NAVIGATION_FORMAT;
    public static final int NODE_GATE_PROOF_FORMAT = MapCompatibility.NODE_GATE_PROOF_NAVIGATION_FORMAT;
    public static final int CORRIDOR_ENVELOPE_FORMAT = MapCompatibility.CORRIDOR_ENVELOPE_NAVIGATION_FORMAT;
    static final int MAGIC = 0x564e5047;
    private static final String MOVEMENT_PROFILE_HASH = NavigationBytes.contentHash(
        NavigationMovementProfile.V5.id().getBytes(java.nio.charset.StandardCharsets.UTF_8), () -> {});
    public static final int HEADER_BYTES = 4 * 2 + 8 * 7 + 4 + 32 * 2;
    // Both overlay formats retain the original physical section offsets and add a root footer.
    public static final int CURRENT_HEADER_BYTES = HEADER_BYTES + PathAssetDirectory.ROOT_BYTES;
    private static final int COMPILATION_FINGERPRINT_BYTES = 32;
    static final int SHARDED_CONTEXT_BYTES = Long.BYTES + COMPILATION_FINGERPRINT_BYTES;
    public static final int SHARDED_HEADER_BYTES = ShardedNavigationFile.HEADER_BYTES + SHARDED_CONTEXT_BYTES
        + RoadAssetDirectory.ROOT_BYTES;
    public static final int ROUTING_HEADER_BYTES = SHARDED_HEADER_BYTES + PhysicalRoutingHierarchy.BYTES;

    static int contextBytes(int format) { return PhysicalRoutingHeader.contextBytes(format); }

    public static PhysicalRoutingHierarchy routingHierarchy(byte[] header) throws IOException {
        return PhysicalRoutingHeader.hierarchy(header);
    }

    public static final int MAX_ROAD_TRANSFER_BYTES = RoadAssetDirectory.MAX_TRANSFER_BYTES;
    public static final int MAX_PATH_TRANSFER_BYTES = PathAssetDirectory.MAX_TRANSFER_BYTES;
    private static final int MAX_DIRECTORY_DEPTH = 63;
    public static final int MAX_TRANSFER_BYTES = NavigationPageCodec.MAX_BYTES
        + MAX_DIRECTORY_DEPTH * (1 + NavigationPageDirectory.BRANCH_BYTES) + 1;
    public static final int MAX_SHARDED_TRANSFER_BYTES = ShardedNavigationDirectory.MAX_TRANSFER_BYTES;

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
    private final ShardedNavigationFile sharded;
    private final RoadAssetDirectory.Root roads;

    private PagedNavigationFile(FileChannel file, Root root, NavigationArtifactIdentity identity, byte[] header,
            PathAssetDirectory.Root paths, ShardedNavigationFile sharded, RoadAssetDirectory.Root roads) {
        this.file = file;
        this.root = root;
        this.identity = identity;
        this.header = header;
        this.paths = paths;
        this.sharded = sharded;
        this.roads = roads;
    }

    public long revision() { return root.revision(); }
    public Totals totals() { return root.totals(); }
    public NavigationArtifactIdentity identity() { return identity; }
    public byte[] header() { return header.clone(); }

    public void validate(List<PositionRegion> destinations, Runnable checkpoint) throws IOException {
        validate(destinations, Path.of(System.getProperty("java.io.tmpdir")), checkpoint);
    }

    public void validate(List<PositionRegion> destinations, Path scratchDirectory, Runnable checkpoint) throws IOException {
        if (sharded == null) new PagedNavigationValidation(this, checkpoint).verify(destinations, scratchDirectory);
        else PagedNavigationValidation.verifySharded(this, destinations, scratchDirectory, checkpoint);
    }

    public void validate(View source, Path scratch, Runnable checkpoint) throws IOException {
        PagedNavigationValidation.verifySharded(this, source, scratch, checkpoint);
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
        int version = version(readFully(file, 0, 2 * Integer.BYTES, checkpoint));
        if (shardedPaths(version)) return openSharded(file, version, checkpoint);
        byte[] header = readFully(file, 0, HEADER_BYTES, checkpoint);
        long length = file.size();
        long physicalLength = physicalLength(header);
        PathAssetDirectory.Root paths = null;
        if (supportsPaths(version)) {
            if (physicalLength < HEADER_BYTES || physicalLength > length - PathAssetDirectory.ROOT_BYTES)
                throw new InvalidNavigationArtifactException("Invalid physical navigation sector length");
            byte[] extension = readFully(file, length - PathAssetDirectory.ROOT_BYTES, PathAssetDirectory.ROOT_BYTES, checkpoint);
            paths = PathAssetDirectory.decodeRoot(ByteBuffer.wrap(extension), physicalLength, length, version);
            header = java.util.Arrays.copyOf(header, CURRENT_HEADER_BYTES);
            System.arraycopy(extension, 0, header, HEADER_BYTES, extension.length);
        }
        var root = decodeRoot(ByteBuffer.wrap(header, 0, HEADER_BYTES), paths == null ? length : physicalLength);
        var identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, checkpoint), version,
            NavigationMovementProfile.V5.id());
        return new PagedNavigationFile(file, root, identity, header, paths, null, null);
    }

    private static PagedNavigationFile openSharded(FileChannel file, int format, Runnable checkpoint) throws IOException {
        var header = java.util.Arrays.copyOf(readFully(file, 0, ShardedNavigationFile.HEADER_BYTES, checkpoint),
            routingHierarchyFormat(format) ? ROUTING_HEADER_BYTES : SHARDED_HEADER_BYTES);
        long sectorLength = PhysicalRoutingHeader.pathStart(header, format) - contextBytes(format);
        long length = file.size();
        if (sectorLength > length - contextBytes(format) - RoadAssetDirectory.ROOT_BYTES)
            throw new InvalidNavigationArtifactException("Invalid sharded navigation sector length");
        int pathStart = ShardedNavigationFile.HEADER_BYTES + contextBytes(format);
        var context = readFully(file, sectorLength, contextBytes(format), checkpoint);
        var extension = readFully(file, length - RoadAssetDirectory.ROOT_BYTES, RoadAssetDirectory.ROOT_BYTES, checkpoint);
        System.arraycopy(context, 0, header, ShardedNavigationFile.HEADER_BYTES, context.length);
        System.arraycopy(extension, 0, header, pathStart, extension.length);
        var roads = RoadAssetDirectory.root(ByteBuffer.wrap(extension), sectorLength + contextBytes(format), length);
        var sharded = ShardedNavigationFile.decodeRoot(file, header, sectorLength);
        var root = new Root(shardedRevision(header), sectorLength + contextBytes(format), 0, new Totals(0, 0, 0), null);
        var identity = new NavigationArtifactIdentity(NavigationBytes.contentHash(header, checkpoint), format, movement(format).id());
        return new PagedNavigationFile(file, root, identity, header, null, sharded, roads);
    }

    public static boolean supports(int format) { return format == HISTORICAL_FORMAT || supportsPaths(format); }

    public static boolean supportsPaths(int format) {
        return format == STRAIGHT_PATH_FORMAT || routedPaths(format);
    }

    public static boolean routedPaths(int format) {
        return format == ROUTED_OVERLAY_FORMAT || shardedPaths(format);
    }

    public static boolean shardedPaths(int format) { return format == SHARDED_ROUTED_FORMAT || stableDestinations(format); }

    public static boolean stableDestinations(int format) {
        return format == STABLE_DESTINATION_FORMAT || format == DESTINATION_HINTS_FORMAT || routingHierarchyFormat(format);
    }

    public static boolean nodeGateProofs(int format) {
        return format == NODE_GATE_PROOF_FORMAT || format == CORRIDOR_ENVELOPE_FORMAT;
    }

    static boolean routingHierarchyFormat(int format) {
        return format == ROUTING_HIERARCHY_FORMAT || format == CROSSING_HIERARCHY_FORMAT || format == FORMAT_VERSION
            || MapCompatibility.authoredProofFormat(format);
    }

    public static NavigationMovementProfile movement(int format) {
        return format == FORMAT_VERSION || MapCompatibility.authoredProofFormat(format)
            ? NavigationMovementProfile.V6 : NavigationMovementProfile.V5;
    }

    public static int detectFormat(InputStream input) throws IOException {
        var header = new DataInputStream(input);
        if (header.readInt() != MAGIC) return 0;
        int format = header.readInt();
        return supports(format) ? format : 0;
    }

    public static boolean hasHeader(InputStream input) throws IOException { return detectFormat(input) != 0; }

    public static int version(byte[] header) throws IOException { return validateVersion(ByteBuffer.wrap(header)); }

    private static int validateVersion(ByteBuffer input) throws IOException {
        if (input.remaining() < 8 || input.getInt() != MAGIC)
            throw new InvalidNavigationArtifactException("Invalid paged navigation magic");
        int version = input.getInt();
        if (!supports(version)) throw new InvalidNavigationArtifactException("Unsupported paged navigation format");
        return version;
    }

    static long physicalLength(byte[] header) {
        return ByteBuffer.wrap(header).getLong(Integer.BYTES * 2 + Long.BYTES);
    }

    @FunctionalInterface
    public interface PathProducer {
        List<ValidationIssue> compile(PathNetworkCompiler.Output output) throws IOException;
    }

    public static List<ValidationIssue> sealPaths(Path artifact, PathNetworkDefinition source, PathProducer producer,
            Runnable checkpoint) throws IOException {
        return PathAssetDirectory.seal(artifact, source, producer, STRAIGHT_PATH_FORMAT, checkpoint);
    }

    public static List<ValidationIssue> sealRoutedPaths(Path artifact, PathNetworkDefinition source, PathProducer producer,
            Runnable checkpoint) throws IOException {
        return PathAssetDirectory.seal(artifact, source, producer, ROUTED_OVERLAY_FORMAT, checkpoint);
    }

    public static List<ValidationIssue> sealShardedPaths(Path artifact, String physicalIdentity, long revision,
            NavigationValidationInput input, PathProducer producer, Runnable checkpoint) throws IOException {
        return sealShardedPaths(artifact, physicalIdentity, revision, input.pathDigest(), input.compilationFingerprint(),
            SHARDED_ROUTED_FORMAT, producer, checkpoint);
    }

    public static List<ValidationIssue> sealShardedPaths(Path artifact, String physicalIdentity, long revision,
            String pathDigest, String compilationFingerprint, int format, PathProducer producer, Runnable checkpoint) throws IOException {
        if (MapCompatibility.authoredProofFormat(format))
            throw new IllegalArgumentException("Corridor proof format requires a pinned-source seal");
        return RoadArtifactWriter.seal(artifact, physicalIdentity, revision, pathDigest, compilationFingerprint, format, producer,
            checkpoint);
    }

    public static List<ValidationIssue> sealCorridorProofs(Path artifact, String physicalIdentity,
            MapDefinition definition, View source, PathProducer producer, Runnable checkpoint) throws IOException {
        return RoadArtifactWriter.sealCorridorProofs(artifact, physicalIdentity, definition, source, CORRIDOR_ENVELOPE_FORMAT,
            producer, checkpoint);
    }

    public void validatePaths(NavigationValidationInput input, Runnable checkpoint) throws IOException {
        validatePaths(input, Path.of(System.getProperty("java.io.tmpdir")), checkpoint);
    }

    public void validatePaths(NavigationValidationInput input, Path scratch, Runnable checkpoint) throws IOException {
        if (roads != null) {
            roadValidator(input.pathDigest(), input.compilationFingerprint(), scratch, checkpoint).verify(input);
            return;
        }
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

    public void validatePaths(View pinned, String pathDigest,
            String compilationFingerprint, Path scratch, Runnable checkpoint) throws IOException {
        roadValidator(pathDigest, compilationFingerprint, scratch, checkpoint).verify(pinned);
    }

    private RoadArtifactValidation roadValidator(String pathDigest, String compilationFingerprint, Path scratch,
            Runnable checkpoint) throws IOException {
        if (roads == null) throw new InvalidNavigationArtifactException("Pinned source requires sharded road navigation");
        int from = ShardedNavigationFile.HEADER_BYTES + Long.BYTES;
        String fingerprint = HexFormat.of().formatHex(header, from, from + COMPILATION_FINGERPRINT_BYTES);
        if (!fingerprint.equals(compilationFingerprint)) {
            throw new InvalidNavigationArtifactException("Navigation compilation fingerprint mismatch");
        }
        if (!roads.pathDigest().equals(pathDigest)) {
            throw new InvalidNavigationArtifactException("Navigation source path definition mismatch");
        }
        return new RoadArtifactValidation(new RoadAssetDirectory.Reader(file, roads, root.length(), checkpoint), sharded,
            scratch, identity.formatVersion(), checkpoint);
    }

    public boolean hasPathCatalogue() {
        return roads == null ? paths != null && paths.count() != 0 : roads.count() != 0;
    }

    public byte[] transferPath(PathAssetKey key, Runnable checkpoint) throws IOException {
        if (key instanceof RoadAssetKey road) {
            if (roads == null) throw new InvalidNavigationArtifactException("No paged authored navigation section");
            return RoadAssetDirectory.transfer(file, roads, root.length(), road, checkpoint);
        }
        if (paths == null) throw new InvalidNavigationArtifactException("No historical authored navigation section");
        return PathAssetDirectory.transfer(file, paths, root.length(), key, checkpoint);
    }

    public RoadIndex.Page road(RoadAssetKey key, Runnable checkpoint) throws IOException {
        if (roads == null) throw new InvalidNavigationArtifactException("No paged authored navigation section");
        var reader = new RoadAssetDirectory.Reader(file, roads, root.length(), checkpoint);
        return RoadPageCodec.decode(key, reader.lookup(key), identity.formatVersion(), checkpoint);
    }

    @FunctionalInterface
    public interface RouteVisitor {
        void accept(RoadIndex.Descriptor route) throws IOException;
    }

    public void visitRoutes(Path scratch, Runnable checkpoint, RouteVisitor visitor) throws IOException {
        if (roads == null) throw new InvalidNavigationArtifactException("No paged authored navigation section");
        var reader = new RoadAssetDirectory.Reader(file, roads, root.length(), checkpoint);
        reader.visitRoutes(scratch, identity.formatVersion(), visitor);
    }

    public static RoadIndex.Page receiveRoad(byte[] header, RoadAssetKey key, byte[] bytes, Runnable checkpoint) throws IOException {
        return RoadPageCodec.receive(header, key, bytes, checkpoint).page();
    }

    public static RoadIndex.Transfer receiveRoadTransfer(byte[] header, RoadAssetKey key, byte[] bytes, Runnable checkpoint)
            throws IOException {
        return RoadPageCodec.receive(header, key, bytes, checkpoint).transfer(version(header), checkpoint);
    }

    public static boolean hasPaths(byte[] header) throws IOException {
        if (shardedPaths(version(header))) return PhysicalRoutingHeader.roads(header).count() != 0;
        var root = remotePaths(header);
        return root != null && root.count() != 0;
    }

    public static PathCatalogue receiveCatalogue(byte[] header, byte[] transfer,
            Runnable checkpoint) throws IOException {
        return PathAssetCodec.decodeCatalogue(receivePath(header,
            new PathAssetKey.Catalogue(), transfer, checkpoint), shardedPaths(version(header)), checkpoint);
    }

    public static List<CompiledPathPiece> receiveChunk(byte[] header,
            PathAssetKey key, byte[] transfer, Runnable checkpoint) throws IOException {
        if (key instanceof PathAssetKey.Catalogue)
            throw new InvalidNavigationArtifactException("Wrong authored asset kind");
        var payload = receivePath(header, key, transfer, checkpoint);
        int format = version(header);
        return PathAssetCodec.decodeChunk(payload, routedPaths(format), shardedPaths(format), checkpoint).pieces();
    }

    private static byte[] receivePath(byte[] header, PathAssetKey key,
            byte[] transfer, Runnable checkpoint) throws IOException {
        var paths = remotePaths(header);
        if (paths == null) throw new InvalidNavigationArtifactException("No authored navigation root");
        return PathAssetDirectory.receive(paths, PhysicalRoutingHeader.pathStart(header, version(header)), key, transfer, checkpoint);
    }

    private static PathAssetDirectory.Root remotePaths(byte[] header) throws IOException {
        int version = version(header);
        if (shardedPaths(version) || header.length != (supportsPaths(version) ? CURRENT_HEADER_BYTES : HEADER_BYTES))
            throw new InvalidNavigationArtifactException("Invalid historical navigation root");
        if (version == HISTORICAL_FORMAT) return null;
        var extension = ByteBuffer.wrap(header, HEADER_BYTES, PathAssetDirectory.ROOT_BYTES);
        return PathAssetDirectory.decodeRoot(extension, physicalLength(header), extension.getLong(HEADER_BYTES), version);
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

    public long pageStorageOffset(NavigationPageId id, Runnable checkpoint) throws IOException {
        var descriptor = descriptor(id, checkpoint);
        if (descriptor == null) throw new InvalidNavigationArtifactException("Missing navigation page");
        return descriptor.offset();
    }

    public ShardedNavigationFile sharded() { return sharded; }

    public NavigationPageId pageIdAtOrAfter(NavigationPageId id, Runnable checkpoint) throws IOException {
        var descriptor = seek(id, null, checkpoint);
        return descriptor == null || descriptor.id().compareTo(id) < 0 ? null : descriptor.id();
    }

    public NavigationPage page(NavigationPageId id, Runnable checkpoint) throws IOException {
        var descriptor = descriptor(id, checkpoint);
        return descriptor == null ? null : decode(descriptor, checkpoint);
    }

    public byte[] transfer(NavigationPageId id, Runnable checkpoint) throws IOException {
        if (sharded != null) throw new InvalidNavigationArtifactException("Sharded navigation requires a physical page key");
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

    public byte[] transfer(ShardedNavigationPage.Key key, Runnable checkpoint) throws IOException {
        if (sharded == null) throw new InvalidNavigationArtifactException("Historical navigation has no sharded physical pages");
        key.requirePhysical();
        return sharded.transfer(key, checkpoint);
    }

    public byte[] transferBatch(ShardedNavigationPage.Key key, int budget, Runnable checkpoint) throws IOException {
        if (sharded == null) throw new InvalidNavigationArtifactException("Historical navigation has no sharded physical pages");
        key.requirePhysical();
        return sharded.transferBatch(key, budget, checkpoint);
    }

    public static ShardedNavigationFile.ReceivedPage receive(byte[] header, ShardedNavigationPage.Key key, byte[] transfer,
            Runnable checkpoint) throws IOException {
        return remotePhysical(header, key).receive(key, transfer, checkpoint);
    }

    public static List<ShardedNavigationFile.ReceivedPage> receiveBatch(byte[] header, ShardedNavigationPage.Key key,
            byte[] transfer, Runnable checkpoint) throws IOException {
        return remotePhysical(header, key).receiveBatch(key, transfer, checkpoint);
    }

    public static List<ShardedNavigationFile.ReceivedPage> receiveBatch(byte[] header,
            List<ShardedNavigationPage.Key> requested, byte[] transfer, Runnable checkpoint) throws IOException {
        var key = requested.getFirst();
        return remotePhysical(header, key).receiveBatch(key, requested, transfer, checkpoint);
    }

    private static ShardedNavigationFile remotePhysical(byte[] header, ShardedNavigationPage.Key key) throws IOException {
        key.requirePhysical();
        PhysicalRoutingHeader.roads(header);
        return ShardedNavigationFile.decodeRoot(null, header,
            PhysicalRoutingHeader.pathStart(header, version(header)) - contextBytes(version(header)));
    }

    public static long revision(byte[] header) throws IOException {
        if (shardedPaths(version(header))) {
            PhysicalRoutingHeader.roads(header);
            return shardedRevision(header);
        }
        return remoteRoot(header).revision();
    }

    private static long shardedRevision(byte[] header) throws IOException {
        long revision = ByteBuffer.wrap(header).getLong(ShardedNavigationFile.HEADER_BYTES);
        if (revision < 0) throw new InvalidNavigationArtifactException("Invalid sharded navigation revision");
        return revision;
    }

    private static Root remoteRoot(byte[] header) throws IOException {
        if (shardedPaths(version(header)))
            throw new InvalidNavigationArtifactException("Sharded navigation requires a physical page key");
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
