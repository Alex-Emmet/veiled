package net.methanium.veiled.network.payload.gameplay.spatial;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.Identifier;

public record KnockAvailabilityPayload(Identifier dimension, boolean enabled) implements CustomPacketPayload {
    public static final Type<KnockAvailabilityPayload> TYPE = new Type<>(Veiled.id("knock_availability"));
    public static final StreamCodec<RegistryFriendlyByteBuf, KnockAvailabilityPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeIdentifier(value.dimension()); buf.writeBoolean(value.enabled()); },
        buf -> new KnockAvailabilityPayload(buf.readIdentifier(), buf.readBoolean()));

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
