package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapFragmentPayload(RecapKey key, long revision, java.util.UUID requestId, String hash, int index,
        byte[] bytes) implements CustomPacketPayload {
    public static final Type<RecapFragmentPayload> TYPE = new Type<>(Veiled.id("recap_fragment_v2"));
    public RecapFragmentPayload {
        Objects.requireNonNull(key); Objects.requireNonNull(requestId); RecapProtocol.revision(revision); RecapProtocol.hash(hash);
        if (index < 0 || index >= RecapProtocol.LIMITS.maxFragments() || bytes == null
                || bytes.length == 0 || bytes.length > RecapProtocol.LIMITS.maxFragmentBytes())
            throw new IllegalArgumentException("Invalid recap fragment");
        bytes = bytes.clone();
    }
    @Override public byte[] bytes() { return bytes.clone(); }
    public static final StreamCodec<RegistryFriendlyByteBuf, RecapFragmentPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.key.roomEpoch()); buf.writeUUID(value.key.matchId()); buf.writeVarLong(value.revision);
        buf.writeUUID(value.requestId);
        buf.writeUtf(value.hash, 64); buf.writeVarInt(value.index); buf.writeByteArray(value.bytes);
    }, buf -> new RecapFragmentPayload(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarLong(), buf.readUUID(),
        buf.readUtf(64), buf.readVarInt(), buf.readByteArray(RecapProtocol.LIMITS.maxFragmentBytes())));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
