package net.methanium.veiled.network.compatibility;

import net.methanium.veiled.Veiled;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

// This generation is required in both directions before entering play.
public record ReleaseProtocolPayload() implements CustomPacketPayload {
    private static final String PATH = "release_contract_v18";
    public static final Type<ReleaseProtocolPayload> TYPE = new Type<>(Veiled.id(PATH));
    public static final StreamCodec<FriendlyByteBuf, ReleaseProtocolPayload> CODEC = StreamCodec.unit(new ReleaseProtocolPayload());

    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
