package net.methanium.veiled.infrastructure.navigation.direction;

import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.nio.channels.Channels;
import java.nio.channels.FileChannel;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.List;
import java.util.zip.DataFormatException;
import net.methanium.veiled.hosting.catalogue.release.MapCompatibility;
import net.methanium.veiled.infrastructure.navigation.compilation.NavigationCompilationException;
import net.methanium.veiled.infrastructure.navigation.direction.DirectionTable.Piece;
import net.methanium.veiled.spatial.navigation.InvalidNavigationArtifactException;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;

/** One published map: a header, the hash list, then every compressed piece in the order of that list. */
public final class DirectionFile {
    public static final int FORMAT_VERSION = MapCompatibility.DIRECTION_MAP_NAVIGATION_FORMAT;
    public static final String MOVEMENT_PROFILE = MapCompatibility.DIRECTION_MAP_MOVEMENT_PROFILE;
    /** Changes with every constant that shapes routes, so an older map is recompiled instead of reused. */
    public static final String SEMANTICS = String.join("/", "navigation-direction-maps-v1",
        Double.toString(RoadNetwork.NORMAL_COST), Double.toString(RoadNetwork.PREFERRED_COST), Double.toString(RoadNetwork.STRONG_COST),
        Double.toString(RoadNetwork.AGAINST_COST), Integer.toString(DirectionSearch.HOUSE_ENTRY_BLOCKS));

    private static final int MAGIC = 0x56444952;
    private static final int HASH_BYTES = 32;
    private static final int HEADER_BYTES = 2 * Integer.BYTES + Long.BYTES + 3 * HASH_BYTES + Integer.BYTES;

    public record Header(long revision, String pathDigest, String destinationDigest, String compilationFingerprint) {}

    private final FileChannel file;
    private final Header header;
    private final byte[] tableBytes;
    private final DirectionTable table;
    private final long[] offsets;

    private DirectionFile(FileChannel file, Header header, byte[] tableBytes, DirectionTable table) {
        this.file = file;
        this.header = header;
        this.tableBytes = tableBytes;
        this.table = table;
        offsets = new long[table.pieces().size() + 1];
        offsets[0] = HEADER_BYTES + (long) tableBytes.length;
        for (int index = 0; index < table.pieces().size(); index++) offsets[index + 1] = offsets[index] + table.pieces().get(index).storedBytes();
    }

    static void write(FileChannel target, Header header, DirectionTable table, List<byte[]> pieces) throws IOException {
        var encoded = table.encode();
        if (encoded.length > NavigationFragmentLayout.MAX_TABLE_BYTES) throw new NavigationCompilationException("Direction table exceeds its size limit");
        var output = new DataOutputStream(new BufferedOutputStream(Channels.newOutputStream(target), 1 << 16));
        output.writeInt(MAGIC);
        output.writeInt(FORMAT_VERSION);
        output.writeLong(header.revision());
        for (var digest : List.of(header.pathDigest(), header.destinationDigest(), header.compilationFingerprint()))
            output.write(HexFormat.of().parseHex(digest));
        output.writeInt(encoded.length);
        output.write(encoded);
        for (var piece : pieces) output.write(piece);
        output.flush();
    }

    /** The format number, or 0 if this is not a direction map file. */
    public static int format(FileChannel file) throws IOException {
        if (file.size() < HEADER_BYTES) return 0;
        var start = ByteBuffer.wrap(read(file, 0, 2 * Integer.BYTES));
        return start.getInt() == MAGIC ? start.getInt() : 0;
    }

    /** Reads the header and the hash list. The caller keeps ownership of the channel. */
    public static DirectionFile open(FileChannel file) throws IOException {
        if (format(file) != FORMAT_VERSION) throw new InvalidNavigationArtifactException("Unsupported navigation format. Republish the map.");
        var input = new DataInputStream(new ByteArrayInputStream(read(file, 0, HEADER_BYTES)));
        input.skipNBytes(2 * Integer.BYTES);
        var header = new Header(input.readLong(), hex(input), hex(input), hex(input));
        int length = input.readInt();
        if (header.revision() < 0 || length < 1 || length > NavigationFragmentLayout.MAX_TABLE_BYTES || length > file.size() - HEADER_BYTES)
            throw new InvalidNavigationArtifactException("Invalid direction map header");
        var encoded = read(file, HEADER_BYTES, length);
        try {
            var result = new DirectionFile(file, header, encoded, DirectionTable.decode(encoded));
            if (result.offsets[result.offsets.length - 1] != file.size())
                throw new InvalidNavigationArtifactException("Direction map file size differs from its table");
            return result;
        } catch (DataFormatException invalid) {
            throw new InvalidNavigationArtifactException("Invalid direction table", invalid);
        }
    }

    private static String hex(DataInputStream input) throws IOException {
        return HexFormat.of().formatHex(input.readNBytes(HASH_BYTES));
    }

    private static byte[] read(FileChannel file, long offset, int length) throws IOException {
        var buffer = ByteBuffer.allocate(length);
        while (buffer.hasRemaining())
            if (file.read(buffer, offset + buffer.position()) < 0) throw new EOFException("Direction map file ended early");
        return buffer.array();
    }

    public Header header() { return header; }
    public DirectionTable table() { return table; }
    public byte[] tableBytes() { return tableBytes.clone(); }

    /** The compressed bytes of one piece. */
    public byte[] read(int piece) throws IOException {
        return read(file, offsets[piece], table.pieces().get(piece).storedBytes());
    }

    /** Checks every hash, and that each direction map covers exactly the spots of its regions. */
    public void verify(Runnable checkpoint) throws IOException {
        var sizes = new HashMap<Long, Integer>();
        try {
            for (int index = 0; index < table.pieces().size(); index++) {
                checkpoint.run();
                Piece piece = table.pieces().get(index);
                var raw = PieceBytes.expand(read(index), piece.rawBytes());
                if (!PieceBytes.hash(raw).equals(piece.hash())) throw new InvalidNavigationArtifactException("Navigation piece differs from its hash");
                if (piece.map() == DirectionTable.CORE) sizes.put(piece.region(), SpotRegion.decode(raw).size());
                else if (!Integer.valueOf(raw.length).equals(sizes.get(piece.region())))
                    throw new InvalidNavigationArtifactException("Direction map differs from its walkable spots");
            }
        } catch (DataFormatException invalid) {
            throw new InvalidNavigationArtifactException("Invalid navigation piece", invalid);
        }
    }
}
