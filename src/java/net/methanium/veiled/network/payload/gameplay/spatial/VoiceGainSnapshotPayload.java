package net.methanium.veiled.network.payload.gameplay.spatial;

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


import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record VoiceGainSnapshotPayload(Map<UUID, Double> gains) implements CustomPacketPayload {
    public static final Type<VoiceGainSnapshotPayload> TYPE = new Type<>(Veiled.id("voice_gain_snapshot"));
    public static final StreamCodec<RegistryFriendlyByteBuf, VoiceGainSnapshotPayload> CODEC =
        StreamCodec.of(VoiceGainSnapshotPayload::write, VoiceGainSnapshotPayload::read);

    public VoiceGainSnapshotPayload {
        gains = Map.copyOf(gains);
    }

    private static void write(RegistryFriendlyByteBuf buffer, VoiceGainSnapshotPayload payload) {
        buffer.writeVarInt(payload.gains.size());
        payload.gains.entrySet().stream().sorted(Map.Entry.comparingByKey()).forEach(entry -> {
            buffer.writeUUID(entry.getKey());
            buffer.writeDouble(entry.getValue());
        });
    }

    private static VoiceGainSnapshotPayload read(RegistryFriendlyByteBuf buffer) {
        int count = buffer.readVarInt();
        Map<UUID, Double> gains = new LinkedHashMap<>();
        for (int i = 0; i < count; i++) gains.put(buffer.readUUID(), buffer.readDouble());
        return new VoiceGainSnapshotPayload(gains);
    }

    @Override
    public Type<? extends CustomPacketPayload> type() {
        return TYPE;
    }
}
