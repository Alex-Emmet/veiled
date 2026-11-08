package net.methanium.veiled.network.payload.hosting;

import net.methanium.veiled.Veiled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record HostingResponsePayload(byte[] data) implements CustomPacketPayload {
    public static final Type<HostingResponsePayload> TYPE = new Type<>(Veiled.id("hosting_response"));
    public static final StreamCodec<FriendlyByteBuf, HostingResponsePayload> CODEC = StreamCodec.of(
        (buffer, value) -> buffer.writeByteArray(value.data), buffer -> new HostingResponsePayload(buffer.readByteArray(4096)));
    public HostingResponsePayload { data = data.clone(); if (data.length > 4096) throw new IllegalArgumentException("Handshake limit"); }
    @Override public byte[] data() { return data.clone(); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
