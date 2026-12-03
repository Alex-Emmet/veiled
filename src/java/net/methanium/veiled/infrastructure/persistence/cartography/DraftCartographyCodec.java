package net.methanium.veiled.infrastructure.persistence.cartography;

import io.netty.buffer.ByteBuf;
import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.map.cartography.model.MapElement;
import net.methanium.veiled.map.cartography.model.CartographyRows;
import net.methanium.veiled.map.cartography.model.MapHotspot;
import net.methanium.veiled.map.cartography.model.MapPage;
import net.methanium.veiled.map.cartography.model.MapProjection;
import net.methanium.veiled.map.cartography.model.MapWorldRegion;
import net.methanium.veiled.map.cartography.raster.PixelLayer;
import net.methanium.veiled.map.cartography.raster.PixelTile;
import net.methanium.veiled.map.cartography.validation.CartographyLimits;
import net.methanium.veiled.map.cartography.validation.CartographyValidator;
import net.methanium.veiled.network.codec.cartography.MapElementCodec;
import net.methanium.veiled.network.codec.cartography.MapHotspotCodec;
import net.methanium.veiled.network.codec.cartography.MapProjectionCodec;
import net.methanium.veiled.network.codec.cartography.MapWorldRegionCodec;
import net.methanium.veiled.network.codec.cartography.PixelCodec;
import net.minecraft.network.FriendlyByteBuf;

final class DraftCartographyCodec {
    static final int MAX_BLOCK_BYTES = 128 * 1024;
    private static final int FORMAT = 1;

    @FunctionalInterface
    private interface Transform<T> {
        T apply(FriendlyByteBuf buffer) throws IOException;
    }

    static final int HEADER = 0;
    static final Rows<PixelTile> RASTER = new Rows<>(1, (out, tiles) -> PixelCodec.writeLayer(out, new PixelLayer(tiles)),
        in -> PixelCodec.readLayer(in).tiles());
    static final Rows<MapElement> ELEMENTS = rows(2, MapElementCodec::write, MapElementCodec::read);
    static final Rows<MapHotspot> HOTSPOTS = rows(3, MapHotspotCodec::write, MapHotspotCodec::read);
    static final Rows<MapWorldRegion> REGIONS = new Rows<>(4, MapWorldRegionCodec::write, MapWorldRegionCodec::read);

    record Header(String id, String name, int width, int height, MapProjection projection) {
        Header {
            if (!CartographyValidator.validId(id) || width < 1 || height < 1 || !projection.valid()) {
                throw new IllegalArgumentException("Invalid cartography page header");
            }
        }
    }

    record Rows<T>(int type, BiConsumer<FriendlyByteBuf, List<T>> write, Function<FriendlyByteBuf, List<T>> read) {
        byte[] encode(List<T> rows) throws IOException {
            return DraftCartographyCodec.encode(type, buffer -> write.accept(buffer, rows));
        }

        List<T> decode(byte[] raw, int records) throws IOException {
            var rows = DraftCartographyCodec.decode(type, raw, read);
            if (rows.size() != records) throw new IOException("Wrong cartography block record count");
            return rows;
        }
    }

    private DraftCartographyCodec() {}

    static byte[] header(MapPage page) throws IOException {
        return encode(HEADER, out -> {
            out.writeUtf(page.id(), CartographyLimits.ID_LENGTH);
            out.writeUtf(page.displayName(), CartographyLimits.NAME_LENGTH);
            out.writeVarInt(page.width());
            out.writeVarInt(page.height());
            MapProjectionCodec.write(out, page.projection());
        });
    }

    static Header header(byte[] bytes) throws IOException {
        return decode(HEADER, bytes, in -> new Header(in.readUtf(CartographyLimits.ID_LENGTH),
            in.readUtf(CartographyLimits.NAME_LENGTH), MapElementCodec.count(in, CartographyLimits.PAGE_DIMENSION),
            MapElementCodec.count(in, CartographyLimits.PAGE_DIMENSION), MapProjectionCodec.read(in)));
    }

    private static <T> Rows<T> rows(int type, BiConsumer<FriendlyByteBuf, T> write, Function<FriendlyByteBuf, T> read) {
        return new Rows<>(type, (out, rows) -> {
            out.writeVarInt(rows.size());
            for (T row : rows) write.accept(out, row);
        }, in -> {
            int count = MapElementCodec.count(in, CartographyRows.ROWS_PER_BLOCK);
            var rows = new ArrayList<T>(count);
            for (int index = 0; index < count; index++) rows.add(read.apply(in));
            return List.copyOf(rows);
        });
    }

    private static byte[] encode(int type, Consumer<FriendlyByteBuf> writer) throws IOException {
        return withBuffer(Unpooled.buffer(256, MAX_BLOCK_BYTES), buffer -> {
            buffer.writeByte(FORMAT);
            buffer.writeByte(type);
            writer.accept(buffer);
            return ByteBufUtil.getBytes(buffer);
        });
    }

    private static <T> T decode(int type, byte[] raw, Function<FriendlyByteBuf, T> reader) throws IOException {
        return withBuffer(Unpooled.wrappedBuffer(raw), buffer -> {
            if (buffer.readUnsignedByte() != FORMAT || buffer.readUnsignedByte() != type) {
                throw new IOException("Unexpected named draft cartography block format");
            }
            T value = reader.apply(buffer);
            if (buffer.isReadable()) throw new IOException("Trailing cartography block bytes");
            return value;
        });
    }

    private static <T> T withBuffer(ByteBuf bytes, Transform<T> transform) throws IOException {
        try {
            return transform.apply(new FriendlyByteBuf(bytes));
        } catch (RuntimeException invalid) {
            throw new IOException("Invalid named draft cartography block", invalid);
        } finally {
            bytes.release();
        }
    }
}
