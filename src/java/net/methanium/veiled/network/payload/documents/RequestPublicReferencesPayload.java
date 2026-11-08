package net.methanium.veiled.network.payload.documents;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RequestPublicReferencesPayload(UUID roomEpoch) implements CustomPacketPayload {
    public static final Type<RequestPublicReferencesPayload> TYPE = new Type<>(Veiled.id("request_public_references"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestPublicReferencesPayload> CODEC = StreamCodec.of(
        (buf, p) -> buf.writeUUID(p.roomEpoch()), buf -> new RequestPublicReferencesPayload(buf.readUUID()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
