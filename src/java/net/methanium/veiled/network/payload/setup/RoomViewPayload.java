package net.methanium.veiled.network.payload.setup;

import java.util.ArrayList;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.view.*;
import net.methanium.veiled.server.JoinState;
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
            buf.writeVarInt(v.players().size());
            for (var p : v.players()) {
                buf.writeUUID(p.playerId()); buf.writeUtf(p.name(), 64);
                buf.writeByte(switch (p.state()) { case UNDECIDED -> 0; case EXPLICIT_YES -> 1; case EXPLICIT_NO -> 2; });
                buf.writeBoolean(p.online()); buf.writeBoolean(p.included());
                buf.writeBoolean(p.waitingVoice()); buf.writeBoolean(p.ready());
            }
            buf.writeBoolean(v.startStatus().ready());
            buf.writeVarInt(v.startStatus().reasonKeys().size());
            for (var key : v.startStatus().reasonKeys()) buf.writeUtf(key, 256);
            writeId(buf, v.matchId()); writeId(buf, v.resultMatchId());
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
            int count = count(buf, 4096);
            var players = new ArrayList<RoomPlayerView>(count);
            for (int i = 0; i < count; i++) {
                UUID id = buf.readUUID(); String name = buf.readUtf(64);
                var state = switch (buf.readUnsignedByte()) {
                    case 0 -> JoinState.UNDECIDED; case 1 -> JoinState.EXPLICIT_YES; case 2 -> JoinState.EXPLICIT_NO;
                    default -> throw new IllegalArgumentException("Unknown participation state");
                };
                players.add(new RoomPlayerView(id, name, state, buf.readBoolean(), buf.readBoolean(), buf.readBoolean(), buf.readBoolean()));
            }
            boolean ready = buf.readBoolean(); int reasons = count(buf, 256);
            var keys = new ArrayList<String>(reasons);
            for (int i = 0; i < reasons; i++) keys.add(buf.readUtf(256));
            return new RoomViewPayload(new RoomView(epoch, revision, mode, stage, surface, capabilities, config,
                editor, roster, rules, players, new RoomStartStatus(ready, keys), readId(buf), readId(buf),cycle,selection));
        });

    private static long revision(RegistryFriendlyByteBuf buf) {
        long value = buf.readVarLong();
        if (value < 0) throw new IllegalArgumentException("Negative revision");
        return value;
    }
    private static int count(RegistryFriendlyByteBuf buf, int max) {
        int value = buf.readVarInt();
        if (value < 0 || value > max) throw new IllegalArgumentException("Invalid room list size");
        return value;
    }
    private static void writeId(RegistryFriendlyByteBuf buf, UUID id) {
        buf.writeBoolean(id != null); if (id != null) buf.writeUUID(id);
    }
    private static UUID readId(RegistryFriendlyByteBuf buf) { return buf.readBoolean() ? buf.readUUID() : null; }
    @Override public Type<? extends CustomPacketPayload> type() { return TYPE; }
}
