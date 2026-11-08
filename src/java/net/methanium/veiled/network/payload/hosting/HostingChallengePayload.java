package net.methanium.veiled.network.payload.hosting;

import net.methanium.veiled.Veiled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HostingChallengePayload(byte[] data) implements CustomPacketPayload {
    public static final Type<HostingChallengePayload> TYPE = new Type<>(Veiled.id("hosting_challenge"));
    public static final StreamCodec<FriendlyByteBuf, HostingChallengePayload> CODEC = StreamCodec.of(
        (buffer, value) -> buffer.writeByteArray(value.data), buffer -> new HostingChallengePayload(buffer.readByteArray(4096)));
    public HostingChallengePayload { data = data.clone(); if (data.length > 4096) throw new IllegalArgumentException("Handshake limit"); }
    @Override public byte[] data() { return data.clone(); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
