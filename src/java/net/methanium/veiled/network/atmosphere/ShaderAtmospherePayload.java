package net.methanium.veiled.network.atmosphere;

import net.fabricmc.fabric.api.networking.v1.PayloadTypeRegistry;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.server.level.ServerPlayer;

public record ShaderAtmospherePayload(float fogDensity, float cloudDensity, float cloudScale) implements CustomPacketPayload {
    public static final ShaderAtmospherePayload DEFAULT = new ShaderAtmospherePayload(-1, -1, -1);
    public static final Type<ShaderAtmospherePayload> TYPE = new Type<>(Veiled.id("shader_atmosphere_v2"));
    public static final StreamCodec<io.netty.buffer.ByteBuf, ShaderAtmospherePayload> CODEC = StreamCodec.composite(
        ByteBufCodecs.FLOAT, ShaderAtmospherePayload::fogDensity,
        ByteBufCodecs.FLOAT, ShaderAtmospherePayload::cloudDensity,
        ByteBufCodecs.FLOAT, ShaderAtmospherePayload::cloudScale,
        ShaderAtmospherePayload::new);

    public ShaderAtmospherePayload {
        fogDensity = normalize(fogDensity, 0, 1);
        cloudDensity = normalize(cloudDensity, 0, 1);
        cloudScale = normalize(cloudScale, 0.25f, 4);
    }

    public static void register() {
        PayloadTypeRegistry.clientboundPlay().register(TYPE, CODEC);
    }

    public void sendTo(ServerPlayer player) {
        if (ServerPlayNetworking.canSend(player, TYPE)) ServerPlayNetworking.send(player, this);
    }

    private static float normalize(float value, float min, float max) {
        return value >= min && value <= max ? value : -1;
    }

    @Override
    public Type<ShaderAtmospherePayload> type() {
        return TYPE;
    }
}
