package net.methanium.veiled.network.payload.setup.settings;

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
import java.util.List;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record ApplyGameSettingOverridesPayload(List<Change> changes) implements CustomPacketPayload {
    public record Change(String setting, boolean clear, String value) {}
    public static final Type<ApplyGameSettingOverridesPayload> TYPE = new Type<>(Veiled.id("apply_game_settings"));
    public static final StreamCodec<RegistryFriendlyByteBuf, ApplyGameSettingOverridesPayload> CODEC =
        StreamCodec.of(ApplyGameSettingOverridesPayload::write, ApplyGameSettingOverridesPayload::read);
    private static void write(RegistryFriendlyByteBuf buf, ApplyGameSettingOverridesPayload payload) {
        if (payload.changes().size() > 64) throw new IllegalArgumentException("Invalid game setting change count");
        buf.writeVarInt(payload.changes().size());
        for (var change : payload.changes()) {
            buf.writeUtf(change.setting()); buf.writeBoolean(change.clear());
            if (!change.clear()) buf.writeUtf(change.value());
        }
    }
    private static ApplyGameSettingOverridesPayload read(RegistryFriendlyByteBuf buf) {
        int size = buf.readVarInt();
        if (size < 0 || size > 64) throw new IllegalArgumentException("Invalid game setting change count");
        List<Change> changes = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            String setting = buf.readUtf(); boolean clear = buf.readBoolean();
            changes.add(new Change(setting, clear, clear ? "" : buf.readUtf()));
        }
        return new ApplyGameSettingOverridesPayload(List.copyOf(changes));
    }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
