package net.methanium.veiled.network.payload.setup.room;

import net.methanium.veiled.server.connection.*;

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
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.gameplay.*;
import net.methanium.veiled.network.view.gameplay.publicview.*;
import net.methanium.veiled.network.view.gameplay.participant.*;
import net.methanium.veiled.network.view.setup.settings.*;
import net.methanium.veiled.network.view.setup.roster.*;
import net.methanium.veiled.network.view.setup.room.*;
import net.methanium.veiled.network.view.cartography.*;
import net.methanium.veiled.network.view.reference.*;
import net.methanium.veiled.network.view.recap.*;
import net.methanium.veiled.connection.JoinState;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public record RoomViewPayload(RoomView view) implements CustomPacketPayload {
    public static final Type<RoomViewPayload> TYPE = new Type<>(Veiled.id("room_view"));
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
            buf.writeVarInt(RoomProtocolLimits.requireRosterSize(v.players().size()));
            for (var p : v.players()) {
                buf.writeUUID(p.playerId()); buf.writeUtf(p.name(), 64);
                buf.writeByte(switch (p.state()) { case UNDECIDED -> 0; case EXPLICIT_YES -> 1; case EXPLICIT_NO -> 2; });
                buf.writeBoolean(p.online()); buf.writeBoolean(p.included());
                buf.writeEnum(p.presence()); buf.writeEnum(p.readiness()); buf.writeBoolean(p.maySetReady());
            }
            buf.writeBoolean(v.startStatus().ready());
            buf.writeVarInt(v.startStatus().unavailableRosterSize());
            MatchSetupViewCodec.writeIssues(buf, v.startStatus().issues());
            writeId(buf, v.matchId()); writeId(buf, v.resultMatchId());
            buf.writeBoolean(v.joinCode() != null); if (v.joinCode() != null) buf.writeUtf(v.joinCode(), 4);
            buf.writeVarLong(v.preferenceRevision());
            buf.writeNullable(v.lobbyStatus().orElse(null), (buffer, status) -> LobbyStatusViewCodec.write(buf, status));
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
            int count = RoomProtocolLimits.requireRosterSize(buf.readVarInt());
            var players = new ArrayList<RoomPlayerView>(count);
            for (int i = 0; i < count; i++) {
                UUID id = buf.readUUID(); String name = buf.readUtf(64);
                var state = switch (buf.readUnsignedByte()) {
                    case 0 -> JoinState.UNDECIDED; case 1 -> JoinState.EXPLICIT_YES; case 2 -> JoinState.EXPLICIT_NO;
                    default -> throw new IllegalArgumentException("Unknown participation state");
                };
                players.add(new RoomPlayerView(id, name, state, buf.readBoolean(), buf.readBoolean(),
                    buf.readEnum(LobbyPresence.class), buf.readEnum(ReadyState.class), buf.readBoolean()));
            }
            boolean ready = buf.readBoolean();
            int unavailableRosterSize = buf.readVarInt();
            var issues = MatchSetupViewCodec.readIssues(buf);
            return new RoomViewPayload(new RoomView(epoch, revision, mode, stage, surface, capabilities, config,
                editor, roster, rules, players, new RoomStartStatus(ready, issues, unavailableRosterSize),
                readId(buf), readId(buf), cycle, selection, buf.readBoolean() ? buf.readUtf(4) : null,
                revision(buf), java.util.Optional.ofNullable(buf.readNullable(buffer -> LobbyStatusViewCodec.read(buf)))));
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
