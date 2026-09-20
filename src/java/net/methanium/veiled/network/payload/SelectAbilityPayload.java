package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectAbilityPayload(UUID abilityInstance, String targetJson)
        implements CustomPacketPayload {

    public static final Type<SelectAbilityPayload>
        TYPE =
            new Type<>(
                Veiled.id("select_ability")
            );

    public static final StreamCodec<
        RegistryFriendlyByteBuf,
        SelectAbilityPayload
    > CODEC =
        StreamCodec.composite(
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            SelectAbilityPayload::abilityInstance,
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8,
            SelectAbilityPayload::targetJson,
            SelectAbilityPayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
