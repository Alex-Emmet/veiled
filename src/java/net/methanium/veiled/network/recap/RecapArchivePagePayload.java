package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapArchivePagePayload(RecapArchiveWire.Address address, Status status, long ordinal, long row, long part,
        boolean lastPart, String previousCursor, String nextCursor, String hash, byte[] bytes) implements CustomPacketPayload {
    public static final Type<RecapArchivePagePayload> TYPE = new Type<>(Veiled.id("recap_archive_page_v2"));
    public static final int MAX_BYTES = RecapArchiveWire.PAGE_BYTES;

    public enum Status { PRESENT, ABSENT, BUSY, FAILED, RESTART }

    public RecapArchivePagePayload {
        Objects.requireNonNull(address);
        Objects.requireNonNull(status);
        RecapArchiveWire.validateCursor(previousCursor);
        RecapArchiveWire.validateCursor(nextCursor);
        if (status == Status.PRESENT) {
            RecapProtocol.hash(hash);
            if (ordinal < 0 || row < 0 || part < 0 || bytes.length == 0 || bytes.length > MAX_BYTES) {
                throw new IllegalArgumentException("Invalid recap archive page");
            }
        } else if (ordinal != 0 || row != 0 || part != 0 || lastPart || !previousCursor.isEmpty()
                || !nextCursor.isEmpty() || !hash.isEmpty() || bytes.length != 0) {
            throw new IllegalArgumentException("Unexpected body on recap page status");
        }
        bytes = bytes.clone();
    }

    public RecapArchivePagePayload(RecapArchiveWire.Address address, Status status) {
        this(address, status, 0, 0, 0, false, "", "", "", new byte[0]);
    }

    @Override public byte[] bytes() { return bytes.clone(); }
    public int size() { return bytes.length; }

    public static final StreamCodec<RegistryFriendlyByteBuf, RecapArchivePagePayload> CODEC = StreamCodec.of((buf, value) -> {
        value.address.write(buf);
        buf.writeEnum(value.status);
        if (value.status != Status.PRESENT) return;
        buf.writeVarLong(value.ordinal);
        buf.writeVarLong(value.row);
        buf.writeVarLong(value.part);
        buf.writeBoolean(value.lastPart);
        RecapArchiveWire.writeCursor(buf, value.previousCursor);
        RecapArchiveWire.writeCursor(buf, value.nextCursor);
        buf.writeUtf(value.hash, 64);
        buf.writeByteArray(value.bytes);
    }, buf -> {
        var address = RecapArchiveWire.Address.read(buf);
        var status = buf.readEnum(Status.class);
        if (status != Status.PRESENT) return new RecapArchivePagePayload(address, status);
        return new RecapArchivePagePayload(address, status, buf.readVarLong(), buf.readVarLong(), buf.readVarLong(),
            buf.readBoolean(), RecapArchiveWire.readCursor(buf), RecapArchiveWire.readCursor(buf), buf.readUtf(64),
            buf.readByteArray(MAX_BYTES));
    });

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
