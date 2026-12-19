package net.methanium.veiled.spatial.navigation.format;

import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.HASH_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.MAX_PATH_ASSETS;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.MIN_PHYSICAL_PAGE_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.PAGE_BRANCH_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.PAGE_LEAF_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.PATH_DESCRIPTOR_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.REFERENCE_BYTES;
import static net.methanium.veiled.spatial.navigation.format.NavigationFormat.ROAD_LEAF_BYTES;

import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.util.Arrays;
import java.util.HexFormat;
import net.methanium.veiled.hosting.catalogue.archive.PackageHashes;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.map.navigation.PathDefinitionDigest;
import net.methanium.veiled.map.navigation.PathNetworkDefinition;

public final class NavigationArtifactHeader {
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
    public static final int ALL_APPROACHES_FORMAT = MapCompatibility.ALL_APPROACHES_NAVIGATION_FORMAT;
    public static final int INDEXED_CORRIDOR_ENVELOPE_FORMAT = MapCompatibility.INDEXED_CORRIDOR_ENVELOPE_NAVIGATION_FORMAT;
    public static final int MAGIC = 0x564e5047;
    public static final int HEADER_BYTES = 4 * 2 + 8 * 7 + 4 + 32 * 2;
    public static final int PATH_ROOT_BYTES = 2 * Long.BYTES + Integer.BYTES + 3 * HASH_BYTES;
    public static final int CURRENT_HEADER_BYTES = HEADER_BYTES + PATH_ROOT_BYTES;
    public static final int PHYSICAL_HEADER_BYTES = 3 * Long.BYTES + REFERENCE_BYTES;
    public static final int SHARDED_CONTEXT_BYTES = Long.BYTES + HASH_BYTES;
    public static final int ROAD_ROOT_BYTES = 2 * Long.BYTES + HASH_BYTES + REFERENCE_BYTES;
    public static final int HIERARCHY_BYTES = 4096;
    public static final int SHARDED_HEADER_BYTES = PHYSICAL_HEADER_BYTES + SHARDED_CONTEXT_BYTES + ROAD_ROOT_BYTES;
    public static final int ROUTING_HEADER_BYTES = SHARDED_HEADER_BYTES + HIERARCHY_BYTES;

    public static final String AUTHORED_PATH_SEMANTICS = "navigation-authored-paths-v1";
    public static final String ROUTED_OVERLAY_SEMANTICS = "navigation-authored-paths-routed-overlay-v1";
    public static final String SHARDED_ROUTED_SEMANTICS = "navigation-authored-paths-v3";
    private static final byte[] STRAIGHT_CONTRACT = digest(AUTHORED_PATH_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] ROUTED_CONTRACT = digest(ROUTED_OVERLAY_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] SHARDED_CONTRACT = digest(SHARDED_ROUTED_SEMANTICS.getBytes(StandardCharsets.US_ASCII));
    private static final byte[] EMPTY_HASH = digest(new byte[] {2});
    private static final String EMPTY_PATHS = PathDefinitionDigest.of(PathNetworkDefinition.EMPTY);
    private static final String MOVEMENT_PROFILE_HASH = HexFormat.of().formatHex(
        digest(MapCompatibility.LEGACY_MOVEMENT_PROFILE.getBytes(StandardCharsets.UTF_8)));

    private NavigationArtifactHeader() {}

    public static byte[] emptyPathHash() { return EMPTY_HASH.clone(); }

    public static String movementProfileHash() { return MOVEMENT_PROFILE_HASH; }

    public record Reference(long offset, int length, String digest) {}
    public record PageRoot(long revision, long length, long dataEnd, Totals totals, Reference directory) {}
    public record PhysicalRoot(long count, Reference directory) {}
    public record RoadRoot(long length, long count, String pathDigest, Reference directory) {}
    public record PathRoot(long length, long directory, int count, byte[] hash, String pathDigest) {
        public PathRoot { hash = hash.clone(); }
        @Override public byte[] hash() { return hash.clone(); }
    }

    public record Totals(long pages, long nodes, long edges) {
        public Totals {
            if (pages < 0 || nodes < pages || edges < 0 || (pages == 0 && (nodes != 0 || edges != 0)))
                throw new IllegalArgumentException("Invalid navigation page totals");
        }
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

    public static boolean routingHierarchyFormat(int format) {
        return format == ROUTING_HIERARCHY_FORMAT || format == CROSSING_HIERARCHY_FORMAT || format == FORMAT_VERSION
            || format == ALL_APPROACHES_FORMAT || MapCompatibility.authoredProofFormat(format);
    }

    public static int version(byte[] header) throws IOException { return validateVersion(ByteBuffer.wrap(header)); }

    private static int validateVersion(ByteBuffer input) throws IOException {
        if (input.remaining() < 8 || input.getInt() != MAGIC)
            throw new InvalidNavigationArtifactException("Invalid paged navigation magic");
        int version = input.getInt();
        if (!supports(version)) throw new InvalidNavigationArtifactException("Unsupported paged navigation format");
        return version;
    }

    public static long physicalLength(byte[] header) {
        return ByteBuffer.wrap(header).getLong(Integer.BYTES * 2 + Long.BYTES);
    }

    public static long revision(byte[] header) throws IOException {
        int format = version(header);
        if (shardedPaths(format)) {
            decodeShardedRoadRoot(header);
            return ByteBuffer.wrap(header).getLong(PHYSICAL_HEADER_BYTES);
        }
        if (header.length != (supportsPaths(format) ? CURRENT_HEADER_BYTES : HEADER_BYTES))
            throw invalid("Invalid historical navigation root");
        long length = physicalLength(header);
        if (format != HISTORICAL_FORMAT) {
            var extension = ByteBuffer.wrap(header, HEADER_BYTES, PATH_ROOT_BYTES);
            decodePathRoot(extension, length, extension.getLong(HEADER_BYTES), format);
        }
        return decodePageRoot(ByteBuffer.wrap(header, 0, HEADER_BYTES), length).revision();
    }

    private static Reference readPageReference(ByteBuffer input) {
        long offset = input.getLong();
        int length = input.getInt();
        var digest = new byte[HASH_BYTES];
        input.get(digest);
        requirePageReference(offset, length);
        return new Reference(offset, length, HexFormat.of().formatHex(digest));
    }

    public static void requirePageReference(long offset, int length) {
        if (offset < HEADER_BYTES || length != PAGE_LEAF_BYTES && length != PAGE_BRANCH_BYTES)
            throw new IllegalArgumentException("Invalid navigation directory reference");
    }

    public static PageRoot decodePageRoot(ByteBuffer input, long length) throws IOException {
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
                return new PageRoot(revision, length, dataEnd, totals, null);
            }
            var directory = readPageReference(input);
            if (directory.offset() < dataEnd || directory.offset() > length || directory.length() != length - directory.offset())
                throw new InvalidNavigationArtifactException("Invalid navigation directory root location");
            return new PageRoot(revision, length, dataEnd, totals, directory);
        } catch (IllegalArgumentException failure) {
            throw new InvalidNavigationArtifactException("Invalid paged navigation root", failure);
        }
    }

    public static int contextBytes(int format) {
        return SHARDED_CONTEXT_BYTES
            + (routingHierarchyFormat(format) ? HIERARCHY_BYTES : 0);
    }

    public static long pathStart(byte[] header, int format) throws IOException {
        if (!shardedPaths(format)) return ByteBuffer.wrap(header).getLong(Integer.BYTES * 2 + Long.BYTES);
        long physicalLength = ByteBuffer.wrap(header).getLong(Integer.BYTES * 2);
        if (physicalLength < PHYSICAL_HEADER_BYTES || physicalLength > Long.MAX_VALUE - contextBytes(format))
            throw new InvalidNavigationArtifactException("Invalid sharded physical extent");
        return physicalLength + contextBytes(format);
    }

    public static PhysicalRoot decodePhysicalRoot(byte[] bytes, long sectorLength) throws IOException {
        var header = ByteBuffer.wrap(bytes, 0, PHYSICAL_HEADER_BYTES);
        header.getLong();
        long length = header.getLong();
        long count = header.getLong();
        if (length != sectorLength || count < 0 || count > (length - PHYSICAL_HEADER_BYTES) / MIN_PHYSICAL_PAGE_BYTES)
            throw invalid("Invalid sharded physical extent");
        Reference root = null;
        if (count == 0) {
            if (length != PHYSICAL_HEADER_BYTES) throw invalid("Empty physical directory has data");
            while (header.hasRemaining()) {
                if (header.get() != 0) throw invalid("Empty physical directory has a root");
            }
        } else {
            root = readPhysicalReference(header, length);
            if (root.length() != length - root.offset()) throw invalid("Unexpected data after physical directory");
        }
        return new PhysicalRoot(count, root);
    }

    public static Reference readPhysicalReference(ByteBuffer in, long before) throws IOException {
        long offset = in.getLong();
        int length = in.getInt();
        var digest = new byte[HASH_BYTES];
        in.get(digest);
        if (offset < PHYSICAL_HEADER_BYTES || offset > before || length <= 0 || length > before - offset)
            throw invalid("Physical page is outside its recorded extent");
        return new Reference(offset, length, HexFormat.of().formatHex(digest));
    }

    public static RoadRoot decodeRoadRoot(ByteBuffer data, long start, long fileLength) throws IOException {
        long length = data.getLong(), count = data.getLong();
        var digest = new byte[HASH_BYTES];
        data.get(digest);
        if (length != fileLength || length < start || length - start < ROAD_ROOT_BYTES
                || count < 0 || count > (length - start - ROAD_ROOT_BYTES) / ROAD_LEAF_BYTES)
            throw invalid("Invalid road index root");
        long ceiling = length - ROAD_ROOT_BYTES;
        Reference root = null;
        if (count == 0) {
            if (start != ceiling) throw invalid("Unexpected empty road payload extent");
            while (data.hasRemaining()) if (data.get() != 0) throw invalid("Unexpected empty road directory");
        } else {
            root = readPhysicalReference(data, ceiling);
            if (root.offset() < start) throw invalid("Road index reference outside its section");
            if (root.length() != ceiling - root.offset()) throw invalid("Invalid road directory extent");
        }
        return new RoadRoot(length, count, HexFormat.of().formatHex(digest), root);
    }

    public static RoadRoot decodeShardedRoadRoot(byte[] header) throws IOException {
        int format = version(header);
        int expected = routingHierarchyFormat(format)
            ? ROUTING_HEADER_BYTES : SHARDED_HEADER_BYTES;
        if (!shardedPaths(format) || header.length != expected)
            throw new InvalidNavigationArtifactException("Invalid sharded navigation root length or format");
        long start = pathStart(header, format);
        decodePhysicalRoot(header, start - contextBytes(format));
        if (ByteBuffer.wrap(header).getLong(PHYSICAL_HEADER_BYTES) < 0)
            throw new InvalidNavigationArtifactException("Invalid sharded navigation revision");
        int fixed = PHYSICAL_HEADER_BYTES + contextBytes(format);
        var extension = ByteBuffer.wrap(header, fixed, ROAD_ROOT_BYTES);
        return decodeRoadRoot(extension, start, extension.getLong(fixed));
    }

    public static ByteBuffer pathContract(int format) {
        return ByteBuffer.wrap(switch (format) {
            case SHARDED_ROUTED_FORMAT -> SHARDED_CONTRACT;
            case ROUTED_OVERLAY_FORMAT -> ROUTED_CONTRACT;
            default -> STRAIGHT_CONTRACT;
        }).asReadOnlyBuffer();
    }

    public static PathRoot decodePathRoot(ByteBuffer in, long physicalLength, long fileLength, int format) throws IOException {
        long length = in.getLong();
        long directory = in.getLong();
        int count = in.getInt();
        byte[] contract = new byte[HASH_BYTES];
        byte[] hash = new byte[HASH_BYTES];
        byte[] source = new byte[HASH_BYTES];
        in.get(contract).get(hash).get(source);
        String pathDigest = HexFormat.of().formatHex(source);
        if (length != fileLength || physicalLength < HEADER_BYTES || length < PATH_ROOT_BYTES)
            throw invalid("Invalid authored navigation file extent");
        long end = length - PATH_ROOT_BYTES;
        if (end < physicalLength || directory < physicalLength || directory > end
                || count < 0 || count > MAX_PATH_ASSETS || !ByteBuffer.wrap(contract).equals(pathContract(format))
                || (count == 0) != pathDigest.equals(EMPTY_PATHS)
                || count == 0 && (directory != physicalLength || !Arrays.equals(hash, EMPTY_HASH))) {
            throw invalid("Invalid authored navigation root");
        }
        long directoryBytes = count == 0 ? 0 : (long) count * PATH_DESCRIPTOR_BYTES + (2L * leaves(count) - 1) * HASH_BYTES;
        if (directoryBytes != end - directory) throw invalid("Invalid authored navigation directory extent");
        return new PathRoot(length, directory, count, hash, pathDigest);
    }

    public static int leaves(int count) { return count == 1 ? 1 : Integer.highestOneBit(count - 1) << 1; }

    private static byte[] digest(byte[] input) {
        return PackageHashes.sha256Digest().digest(input);
    }

    private static InvalidNavigationArtifactException invalid(String message) {
        return new InvalidNavigationArtifactException(message);
    }
}
