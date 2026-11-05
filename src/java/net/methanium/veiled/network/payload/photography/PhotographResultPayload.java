package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PhotographResultPayload(UUID matchId, UUID exposureId, PhotographOutcome outcome, String message)
        implements CustomPacketPayload {
    public static final Type<PhotographResultPayload> TYPE = new Type<>(Veiled.id("photograph_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PhotographResultPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.exposureId());
            buf.writeEnum(value.outcome()); buf.writeUtf(value.message(), 256); },
        buf -> new PhotographResultPayload(buf.readUUID(), buf.readUUID(), buf.readEnum(PhotographOutcome.class), buf.readUtf(256)));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
