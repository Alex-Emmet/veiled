package net.methanium.veiled.network.payload;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ClearAbilitySelectionPayload(UUID abilityInstance) implements CustomPacketPayload {
    public static final Type<ClearAbilitySelectionPayload> TYPE = new Type<>(Veiled.id("clear_ability_selection"));

    public static final StreamCodec<RegistryFriendlyByteBuf, ClearAbilitySelectionPayload> CODEC =
        StreamCodec.composite(
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ClearAbilitySelectionPayload::abilityInstance,
            ClearAbilitySelectionPayload::new
        );

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
