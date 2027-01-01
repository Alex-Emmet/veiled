package net.methanium.veiled.infrastructure.navigation.direction;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import net.minecraft.network.VarInt;

/** Encodes the spots of one region. Positions are relative to the region, so other regions cannot affect the bytes. */
final class RegionCodec {
    static final int VERSION = 1;
    static final byte LADDER = 1, HOUSE = 2, ROAD = 4;
    /** Marks a connection whose target is on a ladder, since a floor spot can share its position. */
    static final byte TO_LADDER = 8;

    private RegionCodec() {}

    static byte[] encode(WalkGraph graph, byte[] flags, int first, int end) {
        var output = Unpooled.buffer((end - first) * 6);
        try {
            output.writeByte(VERSION);
            VarInt.write(output, end - first);
            int spot = first;
            int originX = Math.floorDiv(graph.cellX[first], WalkGraph.REGION_CELLS) * WalkGraph.REGION_CELLS;
            int originZ = Math.floorDiv(graph.cellZ[first], WalkGraph.REGION_CELLS) * WalkGraph.REGION_CELLS;
            for (int x = 0; x < WalkGraph.REGION_CELLS; x++) for (int z = 0; z < WalkGraph.REGION_CELLS; z++) {
                int bottom = spot;
                while (spot < end && graph.cellX[spot] == originX + x && graph.cellZ[spot] == originZ + z) spot++;
                VarInt.write(output, spot - bottom);
            }
            if (spot != end) throw new IllegalArgumentException("Region spots are not in column order");

            int height = 0;
            for (spot = first; spot < end; spot++) {
                writeSigned(output, graph.heights[spot] - height);
                height = graph.heights[spot];
            }
            for (spot = first; spot < end; spot++) output.writeByte(flags[spot] | (graph.ladders[spot] ? LADDER : 0));
            for (spot = first; spot < end; spot++) {
                int steps = 0;
                for (int arc = graph.firstArc[spot]; arc < graph.firstArc[spot + 1]; arc++) {
                    int code = graph.codes[arc] & 255;
                    if (code < WalkGraph.STEP_COUNT) steps |= 1 << code;
                }
                output.writeByte(steps);
            }
            for (spot = first; spot < end; spot++) {
                int start = graph.firstArc[spot];
                while (start < graph.firstArc[spot + 1] && (graph.codes[start] & 255) < WalkGraph.STEP_COUNT) start++;
                VarInt.write(output, graph.firstArc[spot + 1] - start);
                for (int arc = start; arc < graph.firstArc[spot + 1]; arc++) {
                    int target = graph.targets[arc];
                    output.writeByte(graph.traversals[arc] | (graph.ladders[target] ? TO_LADDER : 0));
                    output.writeByte(graph.cellX[target] - graph.cellX[spot]);
                    output.writeByte(graph.cellZ[target] - graph.cellZ[spot]);
                    writeSigned(output, graph.heights[target] - graph.heights[spot]);
                }
            }
            return ByteBufUtil.getBytes(output);
        } finally {
            output.release();
        }
    }

    static void writeSigned(ByteBuf output, int value) { VarInt.write(output, value << 1 ^ value >> 31); }

    static int readSigned(ByteBuf input) {
        int value = VarInt.read(input);
        return value >>> 1 ^ -(value & 1);
    }
}
