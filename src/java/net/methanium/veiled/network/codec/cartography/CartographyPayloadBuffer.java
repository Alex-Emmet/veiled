package net.methanium.veiled.network.codec.cartography;

import io.netty.buffer.ByteBufUtil;
import io.netty.buffer.Unpooled;
import java.util.function.Consumer;
import java.util.function.Function;
import net.methanium.veiled.network.payload.cartography.EditorCartographyPages;
import net.minecraft.network.FriendlyByteBuf;

final class CartographyPayloadBuffer {
    private CartographyPayloadBuffer() {}

    static byte[] encodeEditor(Consumer<FriendlyByteBuf> write) {
        return encode(EditorCartographyPages.MAX_BYTES, write);
    }

    static byte[] encode(int limit, Consumer<FriendlyByteBuf> write) {
        var buffer = new FriendlyByteBuf(Unpooled.buffer(Math.min(256, limit), limit));
        try {
            write.accept(buffer);
            return ByteBufUtil.getBytes(buffer);
        } finally {
            buffer.release();
        }
    }

    static <T> T decode(byte[] bytes, String trailingMessage, Function<FriendlyByteBuf, T> read) {
        var buffer = new FriendlyByteBuf(Unpooled.wrappedBuffer(bytes));
        try {
            var value = read.apply(buffer);
            if (buffer.isReadable()) throw new IllegalArgumentException(trailingMessage);
            return value;
        } finally {
            buffer.release();
        }
    }
}
