package net.methanium.veiled.network.payload.setup.room;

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
