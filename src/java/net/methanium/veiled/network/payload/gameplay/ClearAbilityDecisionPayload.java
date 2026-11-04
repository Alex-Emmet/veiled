package net.methanium.veiled.network.payload.gameplay;

import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ClearAbilityDecisionPayload(UUID matchId, UUID abilityInstance) implements CustomPacketPayload {
    public static final Type<ClearAbilityDecisionPayload> TYPE = new Type<>(Veiled.id("clear_ability_decision"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClearAbilityDecisionPayload> CODEC =
        StreamCodec.composite(ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ClearAbilityDecisionPayload::matchId,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ClearAbilityDecisionPayload::abilityInstance,
            ClearAbilityDecisionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
