package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record StartMatchPayload(java.util.UUID roomEpoch, java.util.UUID operationId, long expectedSetupRevision,long expectedConfigRevision,
        net.methanium.veiled.network.view.setup.room.ReadyToken reviewedContext, long reviewedRosterRevision) implements CustomPacketPayload {
    public StartMatchPayload {
        if (expectedSetupRevision < 0 || expectedConfigRevision < 0 || reviewedRosterRevision < -1
                || reviewedContext == null && reviewedRosterRevision != -1)
            throw new IllegalArgumentException("Invalid start review");
    }
    public StartMatchPayload(java.util.UUID roomEpoch,java.util.UUID operationId,long expectedSetupRevision) {
        this(roomEpoch,operationId,expectedSetupRevision,0,null,-1);
    }
    public static final Type<StartMatchPayload> TYPE = new Type<>(Veiled.id("start_match_v2"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StartMatchPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.roomEpoch()); buf.writeUUID(payload.operationId()); buf.writeVarLong(payload.expectedSetupRevision());
            buf.writeVarLong(payload.expectedConfigRevision()); buf.writeBoolean(payload.reviewedContext()!=null);
            if (payload.reviewedContext()!=null) {
                var context=payload.reviewedContext(); buf.writeUUID(context.roomEpoch()); buf.writeVarLong(context.waitingCycle()); buf.writeVarLong(context.selectionRevision());
                buf.writeVarLong(context.publicRulesRevision()); buf.writeVarLong(context.rosterRevision());
            }
            buf.writeVarLong(payload.reviewedRosterRevision());
        },buf -> {
            var epoch=buf.readUUID(); var operation=buf.readUUID(); long setup=buf.readVarLong(),config=buf.readVarLong();
            var context=buf.readBoolean()?new net.methanium.veiled.network.view.setup.room.ReadyToken(buf.readUUID(),buf.readVarLong(),buf.readVarLong(),buf.readVarLong(),buf.readVarLong()):null;
            return new StartMatchPayload(epoch,operation,setup,config,context,buf.readVarLong());
        });
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
