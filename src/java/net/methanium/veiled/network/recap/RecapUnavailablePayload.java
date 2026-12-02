package net.methanium.veiled.network.recap;

import java.util.Objects;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RecapUnavailablePayload(RecapKey key, long revision, java.util.UUID requestId, RecapUnavailableReason reason) implements CustomPacketPayload {
    public static final Type<RecapUnavailablePayload> TYPE = new Type<>(Veiled.id("recap_unavailable_v2"));
    public RecapUnavailablePayload { Objects.requireNonNull(key); Objects.requireNonNull(requestId); Objects.requireNonNull(reason); RecapProtocol.revision(revision); }
    public static final StreamCodec<RegistryFriendlyByteBuf, RecapUnavailablePayload> CODEC = StreamCodec.of((buf, value) -> {
        buf.writeUUID(value.key.roomEpoch()); buf.writeUUID(value.key.matchId()); buf.writeVarLong(value.revision);
        buf.writeUUID(value.requestId); buf.writeEnum(value.reason);
    }, buf -> new RecapUnavailablePayload(new RecapKey(buf.readUUID(), buf.readUUID()), buf.readVarLong(), buf.readUUID(), buf.readEnum(RecapUnavailableReason.class)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
