package net.methanium.veiled.network.payload.gameplay.feedback;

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
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record FingerprintResultPayload(UUID matchId, UUID itemId, List<UUID> holders)
        implements CustomPacketPayload {
    public static final Type<FingerprintResultPayload> TYPE = new Type<>(Veiled.id("fingerprint_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf, FingerprintResultPayload> CODEC = StreamCodec.of(
        (buf, value) -> { buf.writeUUID(value.matchId()); buf.writeUUID(value.itemId());
            buf.writeVarInt(value.holders().size()); value.holders().forEach(buf::writeUUID); },
        buf -> { UUID match = buf.readUUID(); UUID item = buf.readUUID(); int count = buf.readVarInt();
            if (count < 0 || count > 3) throw new IllegalArgumentException("Invalid fingerprint count");
            List<UUID> holders = new ArrayList<>(count); for (int i = 0; i < count; i++) holders.add(buf.readUUID());
            return new FingerprintResultPayload(match, item, List.copyOf(holders)); });
    public FingerprintResultPayload { holders = List.copyOf(holders); }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
