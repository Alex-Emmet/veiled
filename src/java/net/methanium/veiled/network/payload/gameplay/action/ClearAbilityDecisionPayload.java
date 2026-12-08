package net.methanium.veiled.network.payload.gameplay.action;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ClearAbilityDecisionPayload(GameplayRequestHeader header, UUID matchId, int round, UUID actionHandle) implements CustomPacketPayload {
    public static final Type<ClearAbilityDecisionPayload> TYPE = new Type<>(Veiled.id("clear_ability_decision"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ClearAbilityDecisionPayload> CODEC =
        StreamCodec.composite(
            GameplayRequestHeader.CODEC, ClearAbilityDecisionPayload::header,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ClearAbilityDecisionPayload::matchId,
            ByteBufCodecs.VAR_INT, ClearAbilityDecisionPayload::round,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            ClearAbilityDecisionPayload::actionHandle,
            ClearAbilityDecisionPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
