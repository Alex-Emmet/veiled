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


import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.setup.room.ReadyToken;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RoomReadyResultPayload(UUID operationId,ReadyToken current,Status status,boolean ready) implements CustomPacketPayload {
    public enum Status { ACCEPTED, CONTEXT_CHANGED, NOT_WAITING_PARTICIPANT }
    public static final Type<RoomReadyResultPayload> TYPE=new Type<>(Veiled.id("room_ready_result"));
    public static final StreamCodec<RegistryFriendlyByteBuf,RoomReadyResultPayload> CODEC=StreamCodec.of((b,p) -> {
        b.writeUUID(p.operationId()); b.writeUUID(p.current().roomEpoch()); b.writeVarLong(p.current().waitingCycle()); b.writeVarLong(p.current().selectionRevision());
        b.writeVarLong(p.current().publicRulesRevision()); b.writeVarLong(p.current().rosterRevision());
        b.writeByte(switch (p.status()) { case ACCEPTED -> 0; case CONTEXT_CHANGED -> 1; case NOT_WAITING_PARTICIPANT -> 2; }); b.writeBoolean(p.ready());
    },b -> {
        UUID operation=b.readUUID(); var token=new ReadyToken(b.readUUID(),b.readVarLong(),b.readVarLong(),b.readVarLong(),b.readVarLong());
        var status=switch (b.readUnsignedByte()) { case 0 -> Status.ACCEPTED; case 1 -> Status.CONTEXT_CHANGED; case 2 -> Status.NOT_WAITING_PARTICIPANT;
            default -> throw new IllegalArgumentException("Unknown readiness result"); };
        return new RoomReadyResultPayload(operation,token,status,b.readBoolean());
    });
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
