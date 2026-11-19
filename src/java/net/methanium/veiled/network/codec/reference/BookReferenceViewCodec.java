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


import net.methanium.veiled.network.codec.gameplay.PublicRoleRuleViewCodec;

import java.util.ArrayList;
import java.util.List;

import net.methanium.veiled.network.view.reference.BookReferenceView;
import net.methanium.veiled.network.view.gameplay.publicview.RolePublicView;
import net.methanium.veiled.network.view.setup.roster.RosterConfigurationView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class BookReferenceViewCodec {
    private BookReferenceViewCodec() {}

    public static final StreamCodec<RegistryFriendlyByteBuf, BookReferenceView> CODEC =
        StreamCodec.of(BookReferenceViewCodec::write, BookReferenceViewCodec::read);

    private static void write(RegistryFriendlyByteBuf buffer, BookReferenceView view) {
        buffer.writeVarLong(view.revision());
        var roster = view.baseRoster();
        buffer.writeVarInt(roster.villagers());
        buffer.writeVarInt(roster.burdeners());
        buffer.writeVarInt(roster.accomplices());
        buffer.writeVarInt(roster.instigators());
        buffer.writeVarInt(roster.neutrals());
        buffer.writeVarInt(view.availableRoleIds().size());
        for (String id : view.availableRoleIds()) buffer.writeUtf(id);
        buffer.writeVarInt(view.guaranteedRoleIds().size());
        for (String id : view.guaranteedRoleIds()) buffer.writeUtf(id);
        PublicRoleRuleViewCodec.writeList(buffer, view.publicRoleRules());
        buffer.writeVarInt(view.roles().size());
        for (RolePublicView role : view.roles()) RolePublicViewCodec.write(buffer, role);
    }

    private static BookReferenceView read(RegistryFriendlyByteBuf buffer) {
        long revision = buffer.readVarLong();
        var roster = new RosterConfigurationView(buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt(), buffer.readVarInt());
        int availableCount = readSize(buffer, "available role");
        List<String> available = new ArrayList<>(availableCount);
        for (int i = 0; i < availableCount; i++) available.add(buffer.readUtf());
        int guaranteedCount = readSize(buffer, "guaranteed role");
        List<String> guaranteed = new ArrayList<>(guaranteedCount);
        for (int i = 0; i < guaranteedCount; i++) guaranteed.add(buffer.readUtf());
        var publicRoleRules = PublicRoleRuleViewCodec.readList(buffer);
        int roleCount = readSize(buffer, "role");
        List<RolePublicView> roles = new ArrayList<>(roleCount);
        for (int i = 0; i < roleCount; i++) roles.add(RolePublicViewCodec.read(buffer));
        return new BookReferenceView(revision, roster, available, guaranteed, publicRoleRules, roles);
    }

    private static int readSize(RegistryFriendlyByteBuf buffer, String kind) {
        int size = buffer.readVarInt();
        if (size < 0 || size > 4096) throw new IllegalArgumentException("Invalid book-reference " + kind + " count: " + size);
        return size;
    }
}
