package net.methanium.veiled.network.payload.gameplay.action;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SelectAbilityPayload(GameplayRequestHeader header, UUID matchId, int round, UUID actionHandle, AbilityTargetData target)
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
            GameplayRequestHeader.CODEC, SelectAbilityPayload::header,
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            SelectAbilityPayload::matchId,
            ByteBufCodecs.VAR_INT, SelectAbilityPayload::round,
            net.minecraft.network.codec.ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            SelectAbilityPayload::actionHandle,
            AbilityTargetCodec.CODEC,
            SelectAbilityPayload::target,
            SelectAbilityPayload::new
        );

    @Override
    public Type<? extends
            CustomPacketPayload>
    type() {
        return TYPE;
    }
}
