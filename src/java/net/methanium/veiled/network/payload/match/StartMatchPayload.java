package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record StartMatchPayload(java.util.UUID roomEpoch, java.util.UUID operationId, long expectedSetupRevision) implements CustomPacketPayload {
    public static final Type<StartMatchPayload> TYPE = new Type<>(Veiled.id("start_match"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StartMatchPayload> CODEC = StreamCodec.of(
        (buf, payload) -> { buf.writeUUID(payload.roomEpoch()); buf.writeUUID(payload.operationId()); buf.writeVarLong(payload.expectedSetupRevision()); },
        buf -> new StartMatchPayload(buf.readUUID(), buf.readUUID(), buf.readVarLong()));
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
