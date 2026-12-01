package net.methanium.veiled.network.codec.cartography;

import net.methanium.veiled.map.cartography.raster.*;
import net.methanium.veiled.map.cartography.validation.*;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.io.*;
import java.util.*;
import java.util.zip.*;
import net.minecraft.network.FriendlyByteBuf;

public final class PixelCodec {
    private PixelCodec() {}

    public static void writeLayer(FriendlyByteBuf buffer, PixelLayer layer) {
        buffer.writeVarInt(layer.tiles().size());
        for (var tile : layer.tiles()) writeTile(buffer, tile);
    }

    public static PixelLayer readLayer(FriendlyByteBuf buffer) {
        int count = MapElementCodec.count(buffer, 65536);
        var tiles = new ArrayList<PixelTile>(count);
        long bytes = 0;
        for (int i = 0; i < count; i++) {
            var tile = readTile(buffer);
            bytes = Math.addExact(bytes, tile.encodedBytes());
            if (bytes > CartographyLimits.DOCUMENT_BYTES) throw CartographyValidator.invalid("size");
            tiles.add(tile);
        }
        return new PixelLayer(tiles);
    }

    static void writeTile(FriendlyByteBuf buffer, PixelTile tile) {
        buffer.writeVarInt(tile.tileX());
        buffer.writeVarInt(tile.tileY());
        buffer.writeByteArray(tile.pixels());
    }

    static PixelTile readTile(FriendlyByteBuf buffer) {
        int x = buffer.readVarInt();
        int y = buffer.readVarInt();
        return new PixelTile(x, y, buffer.readByteArray(PixelTile.CELLS * 6));
    }

    public static byte[] compress(List<PixelSpan> spans) {
        boolean wide = false;
        int x = 0, y = 0;
        for (var span : spans) {
            long dx = (long) span.x() - x, dy = (long) span.y() - y;
            if (dx < Short.MIN_VALUE || dx > Short.MAX_VALUE || dy < Short.MIN_VALUE || dy > Short.MAX_VALUE
                    || span.length() > 0xffff) {
                wide = true;
                break;
            }
            x = span.x();
            y = span.y();
        }
        try {
            var bytes = new ByteArrayOutputStream();
            try (var output = new DataOutputStream(new DeflaterOutputStream(bytes))) {
                output.writeInt(wide ? ~spans.size() : spans.size());
                int previousX = 0, previousY = 0;
                for (var span : spans) {
                    if (wide) {
                        output.writeInt(span.x());
                        output.writeInt(span.y());
                        output.writeInt(span.length());
                    } else {
                        output.writeShort(span.x() - previousX);
                        output.writeShort(span.y() - previousY);
                        output.writeShort(span.length());
                        previousX = span.x();
                        previousY = span.y();
                    }
                    output.writeInt(span.color());
                }
            }
            if (bytes.size() > CartographyLimits.ACTION_BYTES - 128) throw CartographyValidator.invalid("gesture_size");
            return bytes.toByteArray();
        } catch (IOException impossible) { throw new UncheckedIOException(impossible); }
    }

    public static List<PixelSpan> decompress(byte[] bytes) {
        try (var input = new DataInputStream(new InflaterInputStream(new ByteArrayInputStream(bytes)))) {
            int header = input.readInt();
            boolean wide = header < 0;
            int count = wide ? ~header : header;
            if (count < 0 || count > CartographyLimits.PIXEL_SPANS) throw CartographyValidator.invalid("gesture_size");
            var spans = new ArrayList<PixelSpan>(count);
            int x = 0, y = 0;
            for (int i = 0; i < count; i++) {
                x = wide ? input.readInt() : Math.addExact(x, input.readShort());
                y = wide ? input.readInt() : Math.addExact(y, input.readShort());
                int length = wide ? input.readInt() : input.readUnsignedShort();
                spans.add(new PixelSpan(x, y, length, input.readInt()));
            }
            if (input.read() != -1) throw new IllegalArgumentException("Trailing pixel patch bytes");
            return List.copyOf(spans);
        } catch (IOException failure) { throw new IllegalArgumentException("Invalid pixel patch", failure); }
    }
}
