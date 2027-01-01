package net.methanium.veiled.network.payload.hosting;

import net.methanium.veiled.Veiled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

/** Tells a verified guest that the host still has to let them in. */
public record HostingWaitingPayload() implements CustomPacketPayload {
    public static final HostingWaitingPayload INSTANCE = new HostingWaitingPayload();
    public static final Type<HostingWaitingPayload> TYPE = new Type<>(Veiled.id("hosting_waiting"));
    public static final StreamCodec<FriendlyByteBuf, HostingWaitingPayload> CODEC = StreamCodec.unit(INSTANCE);

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
