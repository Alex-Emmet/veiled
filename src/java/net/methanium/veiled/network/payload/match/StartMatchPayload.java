package net.methanium.veiled.network.payload.match;

import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record StartMatchPayload(java.util.UUID roomEpoch, java.util.UUID operationId, long expectedSetupRevision,long expectedConfigRevision,
        net.methanium.veiled.network.view.setup.room.ReadyToken reviewedContext,java.util.Set<java.util.UUID> acknowledgedUnreadyPlayers,
        java.util.Set<java.util.UUID> acknowledgedOfflineReservations) implements CustomPacketPayload {
    public StartMatchPayload {
        acknowledgedUnreadyPlayers=java.util.Set.copyOf(acknowledgedUnreadyPlayers);
        acknowledgedOfflineReservations=java.util.Set.copyOf(acknowledgedOfflineReservations);
        RoomProtocolLimits.requireRosterSize(acknowledgedUnreadyPlayers.size());
        RoomProtocolLimits.requireRosterSize(acknowledgedOfflineReservations.size());
        if (expectedSetupRevision < 0 || expectedConfigRevision < 0)
            throw new IllegalArgumentException("Invalid start review");
    }
    public StartMatchPayload(java.util.UUID roomEpoch,java.util.UUID operationId,long expectedSetupRevision) {
        this(roomEpoch,operationId,expectedSetupRevision,0,null,java.util.Set.of(),java.util.Set.of());
    }
    public static final Type<StartMatchPayload> TYPE = new Type<>(Veiled.id("start_match"));
    public static final StreamCodec<RegistryFriendlyByteBuf, StartMatchPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            buf.writeUUID(payload.roomEpoch()); buf.writeUUID(payload.operationId()); buf.writeVarLong(payload.expectedSetupRevision());
            buf.writeVarLong(payload.expectedConfigRevision()); buf.writeBoolean(payload.reviewedContext()!=null);
            if (payload.reviewedContext()!=null) {
                var context=payload.reviewedContext(); buf.writeUUID(context.roomEpoch()); buf.writeVarLong(context.waitingCycle()); buf.writeVarLong(context.selectionRevision());
                buf.writeVarLong(context.publicRulesRevision()); buf.writeVarLong(context.rosterRevision());
            }
            writePlayers(buf,payload.acknowledgedUnreadyPlayers()); writePlayers(buf,payload.acknowledgedOfflineReservations());
        },buf -> {
            var epoch=buf.readUUID(); var operation=buf.readUUID(); long setup=buf.readVarLong(),config=buf.readVarLong();
            var context=buf.readBoolean()?new net.methanium.veiled.network.view.setup.room.ReadyToken(buf.readUUID(),buf.readVarLong(),buf.readVarLong(),buf.readVarLong(),buf.readVarLong()):null;
            return new StartMatchPayload(epoch,operation,setup,config,context,readPlayers(buf),readPlayers(buf));
        });
    private static void writePlayers(RegistryFriendlyByteBuf buffer,java.util.Set<java.util.UUID> players) {
        buffer.writeVarInt(players.size()); players.stream().sorted().forEach(buffer::writeUUID);
    }
    private static java.util.Set<java.util.UUID> readPlayers(RegistryFriendlyByteBuf buffer) {
        int count = RoomProtocolLimits.requireRosterSize(buffer.readVarInt());
        var players=new java.util.HashSet<java.util.UUID>();
        for (int i=0;i<count;i++) if (!players.add(buffer.readUUID())) throw new IllegalArgumentException("Duplicate start review account");
        return players;
    }
    public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
