package net.methanium.veiled.network.payload.gameplay.action;

import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.ByteBufCodecs;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record PassAbilityPayload(GameplayRequestHeader header, UUID matchId, int round, UUID actionHandle) implements CustomPacketPayload {
    public static final Type<PassAbilityPayload> TYPE = new Type<>(Veiled.id("pass_ability"));
    public static final StreamCodec<RegistryFriendlyByteBuf, PassAbilityPayload> CODEC =
        StreamCodec.composite(
            GameplayRequestHeader.CODEC, PassAbilityPayload::header,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            PassAbilityPayload::matchId,
            ByteBufCodecs.VAR_INT, PassAbilityPayload::round,
            ByteBufCodecs.STRING_UTF8.map(UUID::fromString, UUID::toString),
            PassAbilityPayload::actionHandle,
            PassAbilityPayload::new);

    @Override
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
