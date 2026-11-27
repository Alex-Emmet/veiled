package net.methanium.veiled.network.payload.photography;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.world.InteractionHand;

public record RequestPhotographViewPayload(UUID requestId, InteractionHand hand) implements CustomPacketPayload {
    public static final Type<RequestPhotographViewPayload> TYPE = new Type<>(Veiled.id("request_photograph_view"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RequestPhotographViewPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.requestId());
            buf.writeEnum(payload.hand());
        },
        buf -> new RequestPhotographViewPayload(buf.readUUID(), buf.readEnum(InteractionHand.class)));

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
