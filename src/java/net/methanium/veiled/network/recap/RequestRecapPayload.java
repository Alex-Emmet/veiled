package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestRecapPayload(RecapKey key, long revision, java.util.UUID requestId) implements CustomPacketPayload {
    public static final Type<RequestRecapPayload> TYPE = new Type<>(Veiled.id("request_recap_v2"));
    public RequestRecapPayload { Objects.requireNonNull(key); Objects.requireNonNull(requestId); RecapProtocol.revision(revision); }
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestRecapPayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.key.roomEpoch()); buf.writeUUID(value.key.matchId()); buf.writeVarLong(value.revision);
        buf.writeUUID(value.requestId);
    }, buf -> new RequestRecapPayload(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarLong(), buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
