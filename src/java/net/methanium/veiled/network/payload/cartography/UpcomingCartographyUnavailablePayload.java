package net.methanium.veiled.network.payload.cartography;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record UpcomingCartographyUnavailablePayload(long sequence) implements CustomPacketPayload {
    public static final Type<UpcomingCartographyUnavailablePayload> TYPE =
        new Type<>(Veiled.id("upcoming_cartography_unavailable_v1"));
    public static final StreamCodec<RegistryFriendlyByteBuf, UpcomingCartographyUnavailablePayload> CODEC =
        StreamCodec.of((buffer, payload) -> buffer.writeVarLong(payload.sequence()),
            buffer -> new UpcomingCartographyUnavailablePayload(buffer.readVarLong()));

    public UpcomingCartographyUnavailablePayload {
        if (sequence < 1) throw new IllegalArgumentException("Invalid upcoming cartography sequence");
    }

    @Override public Type<UpcomingCartographyUnavailablePayload> type() { return TYPE; }
}
