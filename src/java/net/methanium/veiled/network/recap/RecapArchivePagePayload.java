package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapArchivePagePayload(RecapArchiveWire.Address address, long ordinal, long row, long part,
        boolean lastPart, String nextCursor, String hash, byte[] bytes) implements CustomPacketPayload {
    public static final Type<RecapArchivePagePayload> TYPE = new Type<>(Veiled.id("recap_archive_page_v1"));
    public static final int MAX_BYTES = RecapArchiveWire.PAGE_BYTES;

    public RecapArchivePagePayload {
        Objects.requireNonNull(address);
        RecapArchiveWire.validateCursor(nextCursor);
        RecapProtocol.hash(hash);
        if (ordinal < 0 || row < 0 || part < 0 || bytes == null || bytes.length == 0 || bytes.length > MAX_BYTES) {
            throw new IllegalArgumentException("Invalid recap archive page");
        }
        bytes = bytes.clone();
    }

    @Override public byte[] bytes() { return bytes.clone(); }
    public int size() { return bytes.length; }

    public static final StreamCodec<RegistryFriendlyByteBuf, RecapArchivePagePayload> CODEC = StreamCodec.of((buf, value) -> {
        value.address.write(buf);
        buf.writeVarLong(value.ordinal);
        buf.writeVarLong(value.row);
        buf.writeVarLong(value.part);
        buf.writeBoolean(value.lastPart);
        RecapArchiveWire.writeCursor(buf, value.nextCursor);
        buf.writeUtf(value.hash, 64);
        buf.writeByteArray(value.bytes);
    }, buf -> new RecapArchivePagePayload(RecapArchiveWire.Address.read(buf), buf.readVarLong(), buf.readVarLong(),
        buf.readVarLong(), buf.readBoolean(), RecapArchiveWire.readCursor(buf), buf.readUtf(64), buf.readByteArray(MAX_BYTES)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
