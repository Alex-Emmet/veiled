package net.methanium.veiled.network.codec.reference;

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


import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.minecraft.network.RegistryFriendlyByteBuf;

public final class RolePublicViewCodec {
    private RolePublicViewCodec() {}

    public static void write(RegistryFriendlyByteBuf buffer, RolePublicView value) {
        buffer.writeUtf(value.id());
        buffer.writeUtf(value.name());
        buffer.writeUtf(value.timing());
        buffer.writeUtf(value.ability());
        buffer.writeUtf(value.afterDeath());
        buffer.writeUtf(value.team());
        buffer.writeUtf(value.archetype());
        buffer.writeVarInt(value.complexity());
        buffer.writeVarInt(value.stability());
        buffer.writeVarInt(value.mimicry());
        RuleConceptCodec.write(buffer, value.concepts());
    }

    public static RolePublicView read(RegistryFriendlyByteBuf buffer) {
        return new RolePublicView(buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readUtf(), buffer.readUtf(),
            buffer.readUtf(), buffer.readUtf(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), RuleConceptCodec.read(buffer));
    }
}
