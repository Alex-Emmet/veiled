package net.methanium.veiled.network.payload.gameplay.action;

import net.methanium.veiled.network.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;


import java.util.UUID;
import net.minecraft.network.codec.ByteBufCodecs;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.gameplay.AbilityTargetCodec;
import net.methanium.veiled.network.view.gameplay.participant.AbilityTargetData;
import net.minecraft.network.RegistryFriendlyByteBuf;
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
