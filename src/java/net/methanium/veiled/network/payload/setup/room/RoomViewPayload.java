package net.methanium.veiled.network.payload.setup.room;

import java.util.Optional;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.codec.setup.LobbyStatusViewCodec;
import net.methanium.veiled.network.codec.setup.MatchSetupViewCodec;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.network.view.gameplay.publicview.PlayerSurface;
import net.methanium.veiled.network.view.setup.room.PrivateRoomView;
import net.methanium.veiled.network.view.setup.room.RoomRosterView;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.RoomStartStatus;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.network.view.setup.room.SetupCapabilities;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RoomViewPayload(RoomView view) implements CustomPacketPayload {
    public static final Type<RoomViewPayload> TYPE = new Type<>(Veiled.id("room_view_v3"));
    public static final StreamCodec<RegistryFriendlyByteBuf, RoomViewPayload> CODEC = StreamCodec.of(
        (buf, payload) -> {
            var v = payload.view();
            buf.writeUUID(v.roomEpoch()); buf.writeVarLong(v.roomRevision());
            buf.writeByte(v.mode() == WaitingMode.PRIVATE_ROOM ? 1 : 0);
            buf.writeByte(switch (v.stage()) {
                case WAITING -> 0; case PREPARING -> 1; case MATCH_ACTIVE -> 2;
                case RETURNING -> 3; case RECOVERING -> 4; case CLOSING -> 5;
            });
            buf.writeByte(switch (v.surface()) {
                case PRIVATE_ROOM -> 0; case PREPARING_MATCH -> 1; case ACTIVE_PARTICIPANT -> 2;
                case ACTIVE_OBSERVER -> 3; case PUBLIC_LOBBY -> 4;
            });
            var c = v.capabilities();
            buf.writeBoolean(c.viewReferences()); buf.writeBoolean(c.editSetup());
            buf.writeBoolean(c.startMatch()); buf.writeBoolean(c.manageSharing());
            buf.writeVarLong(v.configRevision()); buf.writeVarLong(v.editorContextRevision()); buf.writeVarLong(v.rosterRevision());
            buf.writeVarLong(v.publicRulesRevision());
            buf.writeVarLong(v.waitingCycle()); buf.writeVarLong(v.selectionRevision());
            var roster = v.roster();
            buf.writeVarLong(roster.revision()); buf.writeVarInt(roster.size()); buf.writeVarInt(roster.online());
            buf.writeVarInt(roster.unready()); buf.writeVarInt(roster.offlineReservations());
            buf.writeNullable(roster.own(), (ignored, player) -> RoomRosterPayload.writePlayer(buf, player));
            RoomRosterPayload.writeRows(buf, v.players());
            buf.writeBoolean(v.startStatus().ready());
            buf.writeVarInt(v.startStatus().unavailableRosterSize());
            MatchSetupViewCodec.writeIssues(buf, v.startStatus().issues());
            writeId(buf, v.matchId()); writeId(buf, v.resultMatchId());
            buf.writeBoolean(v.joinCode() != null); if (v.joinCode() != null) buf.writeUtf(v.joinCode(), 4);
            buf.writeVarLong(v.preferenceRevision());
            buf.writeNullable(v.lobbyStatus().orElse(null), (buffer, status) -> LobbyStatusViewCodec.write(buf, status));
            buf.writeNullable(v.privateRoom().orElse(null), (buffer, room) -> {
                buffer.writeUUID(room.owner());
                buffer.writeUtf(room.ownerName(), 64);
                buffer.writeUtf(room.mapName(), 256);
                buffer.writeVarInt(room.mapCapacity());
            });
        }, buf -> {
            UUID epoch = buf.readUUID(); long revision = revision(buf);
            var mode = switch (buf.readUnsignedByte()) {
                case 0 -> WaitingMode.PUBLIC_LOBBY; case 1 -> WaitingMode.PRIVATE_ROOM;
                default -> throw new IllegalArgumentException("Unknown waiting mode");
            };
            var stage = switch (buf.readUnsignedByte()) {
                case 0 -> RoomStage.WAITING; case 1 -> RoomStage.PREPARING; case 2 -> RoomStage.MATCH_ACTIVE;
                case 3 -> RoomStage.RETURNING; case 4 -> RoomStage.RECOVERING; case 5 -> RoomStage.CLOSING;
                default -> throw new IllegalArgumentException("Unknown room stage");
            };
            var surface = switch (buf.readUnsignedByte()) {
                case 0 -> PlayerSurface.PRIVATE_ROOM; case 1 -> PlayerSurface.PREPARING_MATCH;
                case 2 -> PlayerSurface.ACTIVE_PARTICIPANT; case 3 -> PlayerSurface.ACTIVE_OBSERVER;
                case 4 -> PlayerSurface.PUBLIC_LOBBY;
                default -> throw new IllegalArgumentException("Unknown player surface");
            };
            var capabilities = new SetupCapabilities(buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean());
            long config = revision(buf), editor = revision(buf), roster = revision(buf);
            long rules = revision(buf);
            long cycle=revision(buf), selection=revision(buf);
            var rosterView = new RoomRosterView(revision(buf), buf.readVarInt(), buf.readVarInt(),
                buf.readVarInt(), buf.readVarInt(), buf.readNullable(ignored -> RoomRosterPayload.readPlayer(buf)));
            var players = RoomRosterPayload.readRows(buf);
            if (players.size() != Math.min(RoomProtocolLimits.ROSTER_PAGE_SIZE, rosterView.size())) {
                throw new IllegalArgumentException("Room head does not match the first roster page");
            }
            boolean ready = buf.readBoolean();
            int unavailableRosterSize = buf.readVarInt();
            var issues = MatchSetupViewCodec.readIssues(buf);
            return new RoomViewPayload(new RoomView(epoch, revision, mode, stage, surface, capabilities, config,
                editor, roster, rules, players, new RoomStartStatus(ready, issues, unavailableRosterSize),
                readId(buf), readId(buf), cycle, selection, buf.readBoolean() ? buf.readUtf(4) : null,
                revision(buf), Optional.ofNullable(buf.readNullable(buffer -> LobbyStatusViewCodec.read(buf))), rosterView,
                Optional.ofNullable(buf.readNullable(buffer -> new PrivateRoomView(buffer.readUUID(), buffer.readUtf(64),
                    buffer.readUtf(256), buffer.readVarInt())))));
        });

    private static long revision(RegistryFriendlyByteBuf buf) {
        long value = buf.readVarLong();
        if (value < 0) throw new IllegalArgumentException("Negative revision");
        return value;
    }
    private static void writeId(RegistryFriendlyByteBuf buf, UUID id) {
        buf.writeBoolean(id != null); if (id != null) buf.writeUUID(id);
    }
    private static UUID readId(RegistryFriendlyByteBuf buf) { return buf.readBoolean() ? buf.readUUID() : null; }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
