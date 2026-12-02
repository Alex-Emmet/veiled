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


import java.util.ArrayList;
import net.methanium.veiled.network.view.reference.PublicMatchSettingsView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;

public final class PublicMatchSettingsViewCodec {
    private PublicMatchSettingsViewCodec() {}
    public static final StreamCodec<RegistryFriendlyByteBuf, PublicMatchSettingsView> CODEC = StreamCodec.of(
        (buf, view) -> {
            buf.writeUUID(view.matchId());
            buf.writeVarInt(view.entries().size());
            for (var entry : view.entries()) { buf.writeUtf(entry.settingId()); buf.writeUtf(entry.effectiveValue()); }
        }, buf -> {
            var matchId = buf.readUUID();
            int count = buf.readVarInt();
            if (count < 0 || count > 256) throw new IllegalArgumentException("Invalid public setting count");
            var entries = new ArrayList<PublicMatchSettingsView.Entry>(count);
            for (int i = 0; i < count; i++) entries.add(new PublicMatchSettingsView.Entry(buf.readUtf(), buf.readUtf()));
            return new PublicMatchSettingsView(matchId, entries);
        });
}
