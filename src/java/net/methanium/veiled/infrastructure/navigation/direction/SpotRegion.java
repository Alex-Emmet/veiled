package net.methanium.veiled.infrastructure.navigation.direction;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.Unpooled;
import java.util.zip.DataFormatException;
import net.methanium.veiled.spatial.navigation.TraversalType;
import net.minecraft.network.VarInt;

/** The decoded spots of one region, stored as flat arrays. */
public final class SpotRegion {
    final int[] firstInColumn = new int[WalkGraph.REGION_CELLS * WalkGraph.REGION_CELLS + 1];
    final int[] heights;
    final byte[] flags, steps;
    final int[] firstOther, otherHeights;
    final byte[] otherTraversals, otherX, otherZ;

    private SpotRegion(ByteBuf input) throws DataFormatException {
        if (input.readByte() != RegionCodec.VERSION) throw new DataFormatException("Unknown region version");
        int size = VarInt.read(input);
        if (size < 1 || size > (input.readableBytes() - firstInColumn.length + 1) / 4) throw new DataFormatException("Invalid region size");
        for (int column = 0; column < firstInColumn.length - 1; column++) {
            int count = VarInt.read(input);
            if (count < 0 || count > size - firstInColumn[column]) throw new DataFormatException("Invalid column");
            firstInColumn[column + 1] = firstInColumn[column] + count;
        }
        if (firstInColumn[firstInColumn.length - 1] != size) throw new DataFormatException("Region size differs from its columns");
        heights = new int[size];
        int height = 0;
        for (int spot = 0; spot < size; spot++) heights[spot] = height += RegionCodec.readSigned(input);
        flags = new byte[size];
        input.readBytes(flags);
        steps = new byte[size];
        input.readBytes(steps);
        firstOther = new int[size + 1];
        var others = input.slice();
        for (int spot = 0; spot < size; spot++) {
            int count = VarInt.read(others);
            if (count < 0 || count > WalkGraphBuilder.MAX_OTHER_ARCS) throw new DataFormatException("Invalid connection count");
            firstOther[spot + 1] = firstOther[spot] + count;
            for (int index = 0; index < count; index++) {
                others.skipBytes(3);
                VarInt.read(others);
            }
        }
        int count = firstOther[size];
        otherTraversals = new byte[count];
        otherX = new byte[count];
        otherZ = new byte[count];
        otherHeights = new int[count];
        for (int spot = 0; spot < size; spot++) {
            VarInt.read(input);
            for (int other = firstOther[spot]; other < firstOther[spot + 1]; other++) {
                otherTraversals[other] = input.readByte();
                TraversalType.fromId(otherTraversals[other] & ~RegionCodec.TO_LADDER);
                otherX[other] = input.readByte();
                otherZ[other] = input.readByte();
                otherHeights[other] = RegionCodec.readSigned(input);
            }
        }
        if (input.isReadable()) throw new DataFormatException("Trailing region bytes");
    }

    public static SpotRegion decode(byte[] raw) throws DataFormatException {
        var input = Unpooled.wrappedBuffer(raw);
        try {
            return new SpotRegion(input);
        } catch (RuntimeException invalid) {
            var failure = new DataFormatException("Invalid region");
            failure.initCause(invalid);
            throw failure;
        } finally {
            input.release();
        }
    }

    public int size() { return heights.length; }

    boolean ladder(int spot) { return (flags[spot] & RegionCodec.LADDER) != 0; }
}
