package net.methanium.veiled.network.payload.setup.roster;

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


import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.RosterSetupViewCodec;
import net.methanium.veiled.network.view.setup.roster.RosterSetupView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RosterSetupPayload(RosterSetupView view, boolean open) implements CustomPacketPayload {
    public static final Type<RosterSetupPayload> TYPE = new Type<>(Veiled.id("roster_setup_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RosterSetupPayload> CODEC =
        StreamCodec.composite(RosterSetupViewCodec.CODEC, RosterSetupPayload::view,
            net.minecraft.network.codec.ByteBufCodecs.BOOL, RosterSetupPayload::open, RosterSetupPayload::new);
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
