package net.methanium.veiled.network.payload.cartography;

import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class PathSourceProtocol {
    public static final int CHUNK_ROWS = 256;
    public static final int CHUNK_BYTES = CHUNK_ROWS * 50 + 2;

    private PathSourceProtocol() {}

    public record Request(UUID session, UUID transfer, long revision, long base, int sequence) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("map_editor_path_source_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buf, value) -> writeIdentity(buf, value.session(), value.transfer(), value.revision(), value.base(), value.sequence()),
            buf -> new Request(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarLong(), buf.readVarInt()));

        public Request { validateIdentity(session, transfer, revision, base, sequence); }

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(UUID session, UUID transfer, long revision, long base, int sequence,
            String completionDigest, byte[] bytes) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("map_editor_path_source_page_v3"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of((buf, value) -> {
            writeIdentity(buf, value.session(), value.transfer(), value.revision(), value.base(), value.sequence());
            buf.writeUtf(value.completionDigest(), 64);
            buf.writeByteArray(value.bytes);
        }, buf -> new Page(buf.readUUID(), buf.readUUID(), buf.readVarLong(), buf.readVarLong(), buf.readVarInt(),
            buf.readUtf(64), buf.readByteArray(CHUNK_BYTES)));

        public Page {
            validateIdentity(session, transfer, revision, base, sequence);
            if ((!completionDigest.isEmpty() && !completionDigest.matches("[0-9a-f]{64}"))
                    || bytes.length == 0 || bytes.length > CHUNK_BYTES) {
                throw new IllegalArgumentException("Invalid path source page");
            }
            bytes = bytes.clone();
        }

        @Override public byte[] bytes() { return bytes.clone(); }
        @Override public Type<Page> type() { return TYPE; }
    }

    private static void validateIdentity(UUID session, UUID transfer, long revision, long base, int sequence) {
        Objects.requireNonNull(session);
        Objects.requireNonNull(transfer);
        if (revision < 0 || base < -1 || base >= revision || sequence < 0)
            throw new IllegalArgumentException("Invalid path source transfer identity");
    }

    private static void writeIdentity(RegistryFriendlyByteBuf buf, UUID session, UUID transfer, long revision, long base, int sequence) {
        buf.writeUUID(session);
        buf.writeUUID(transfer);
        buf.writeVarLong(revision);
        buf.writeVarLong(base);
        buf.writeVarInt(sequence);
    }
}
