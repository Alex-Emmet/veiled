package net.methanium.veiled.network.payload.setup.room;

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
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record SetRoomReadyPayload(java.util.UUID operationId,ReadyToken token, boolean ready) implements CustomPacketPayload {
    public SetRoomReadyPayload(ReadyToken token,boolean ready) { this(java.util.UUID.randomUUID(),token,ready); }
    public static final Type<SetRoomReadyPayload> TYPE = new Type<>(Veiled.id("room_ready"));
    public static final StreamCodec<RegistryFriendlyByteBuf, SetRoomReadyPayload> CODEC = StreamCodec.of(
        (b, p) -> {
            b.writeUUID(p.operationId()); b.writeUUID(p.token().roomEpoch()); b.writeVarLong(p.token().waitingCycle()); b.writeVarLong(p.token().selectionRevision());
            b.writeVarLong(p.token().publicRulesRevision()); b.writeVarLong(p.token().rosterRevision()); b.writeBoolean(p.ready());
        },
        b -> new SetRoomReadyPayload(b.readUUID(),new ReadyToken(b.readUUID(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong()), b.readBoolean()));
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
