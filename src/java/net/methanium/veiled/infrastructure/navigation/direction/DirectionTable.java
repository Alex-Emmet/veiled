package net.methanium.veiled.infrastructure.navigation.direction;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.HashSet;
import java.util.HexFormat;
import java.util.List;
import java.util.UUID;
import java.util.zip.DataFormatException;
import net.methanium.veiled.map.navigation.DestinationKey;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.minecraft.network.VarInt;

/** The hash list: every piece of a published map, and the destination each direction map leads to. */
public record DirectionTable(List<Destination> destinations, List<Piece> pieces) {
    /** The map number of the pieces that hold walkable spots. Direction maps count from zero. */
    public static final int CORE = -1;
    private static final int PIECE_BYTES = 37;

    public record Destination(UUID id, DestinationKey key) {}

    /** @param hash SHA-256 of the expanded bytes */
    public record Piece(int map, long region, int rawBytes, int storedBytes, String hash) {}

    public DirectionTable {
        destinations = List.copyOf(destinations);
        pieces = List.copyOf(pieces);
    }

    /** The direction map for a guidance target, or -1 if the map was published without that destination. */
    public int find(UUID id, DestinationKey key) {
        int exact = findExact(id, key);
        if (exact >= 0) return exact;
        for (int index = 0; index < destinations.size(); index++) if (destinations.get(index).key().equals(key)) return index;
        return -1;
    }

    /** Finds the named destination without substituting a different one at the same position. */
    public int findExact(UUID id, DestinationKey key) {
        for (int index = 0; index < destinations.size(); index++) {
            var destination = destinations.get(index);
            if (destination.id().equals(id) && destination.key().equals(key)) return index;
        }
        return -1;
    }

    public byte[] encode() {
        var output = Unpooled.buffer(destinations.size() * 48 + pieces.size() * 44 + 16);
        try {
            output.writeByte(RegionCodec.VERSION);
            VarInt.write(output, destinations.size());
            for (var destination : destinations) {
                output.writeLong(destination.id().getMostSignificantBits()).writeLong(destination.id().getLeastSignificantBits());
                output.writeBytes(HexFormat.of().parseHex(destination.key().digest()));
            }
            VarInt.write(output, pieces.size());
            for (var piece : pieces) {
                VarInt.write(output, piece.map() + 1);
                RegionCodec.writeSigned(output, (int) (piece.region() >> 32));
                RegionCodec.writeSigned(output, (int) piece.region());
                VarInt.write(output, piece.rawBytes());
                VarInt.write(output, piece.storedBytes());
                output.writeBytes(HexFormat.of().parseHex(piece.hash()));
            }
            return ByteBufUtil.getBytes(output);
        } finally {
            output.release();
        }
    }

    public static DirectionTable decode(byte[] bytes) throws DataFormatException {
        if (bytes.length > NavigationFragmentLayout.MAX_TABLE_BYTES) throw new DataFormatException("Direction table exceeds its size limit");
        var input = Unpooled.wrappedBuffer(bytes);
        try {
            return decode(input);
        } catch (RuntimeException invalid) {
            var failure = new DataFormatException("Invalid direction table");
            failure.initCause(invalid);
            throw failure;
        } finally {
            input.release();
        }
    }

    private static DirectionTable decode(ByteBuf input) {
        if (input.readByte() != RegionCodec.VERSION) throw new IllegalArgumentException("Unknown direction table version");
        var destinations = new Destination[count(input, 48, NavigationFragmentLayout.MAX_DESTINATIONS)];
        var hash = new byte[32];
        for (int index = 0; index < destinations.length; index++) {
            var id = new UUID(input.readLong(), input.readLong());
            input.readBytes(hash);
            destinations[index] = new Destination(id, new DestinationKey(HexFormat.of().formatHex(hash)));
        }
        var pieces = new Piece[count(input, PIECE_BYTES, Integer.MAX_VALUE)];
        var seen = new HashSet<List<Long>>();
        for (int index = 0; index < pieces.length; index++) {
            int map = VarInt.read(input) - 1;
            long region = WalkGraph.columnKey(RegionCodec.readSigned(input), RegionCodec.readSigned(input));
            int raw = VarInt.read(input), stored = VarInt.read(input);
            input.readBytes(hash);
            if (map < CORE || map >= destinations.length || raw < 1 || raw > PieceBytes.MAX_RAW_BYTES
                    || stored < 1 || stored > NavigationFragmentLayout.MAX_PIECE_BYTES || !seen.add(List.of((long) map, region)))
                throw new IllegalArgumentException("Invalid direction piece");
            pieces[index] = new Piece(map, region, raw, stored, HexFormat.of().formatHex(hash));
        }
        if (input.isReadable()) throw new IllegalArgumentException("Trailing direction table bytes");
        return new DirectionTable(List.of(destinations), List.of(pieces));
    }

    private static int count(ByteBuf input, int bytes, int maximum) {
        int count = VarInt.read(input);
        if (count < 0 || count > maximum || count > input.readableBytes() / bytes) throw new IllegalArgumentException("Invalid count");
        return count;
    }
}
