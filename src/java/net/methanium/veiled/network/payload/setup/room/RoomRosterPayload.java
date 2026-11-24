package net.methanium.veiled.network.payload.setup.room;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.connection.JoinState;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.network.view.setup.room.LobbyPresence;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.minecraft.network.RegistryFriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;

public final class RoomRosterPayload {
    private RoomRosterPayload() {}

    public record Cursor(UUID epoch, long revision, int offset) {
        public Cursor {
            Objects.requireNonNull(epoch);
            if (revision < 0 || offset < 0 || offset % RoomProtocolLimits.ROSTER_PAGE_SIZE != 0) {
                throw new IllegalArgumentException("Invalid room roster cursor");
            }
        }
    }

    public record Request(Cursor cursor) implements CustomPacketPayload {
        public static final Type<Request> TYPE = new Type<>(Veiled.id("room_roster_request_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Request> CODEC = StreamCodec.of(
            (buffer, request) -> writeCursor(buffer, request.cursor()), buffer -> new Request(readCursor(buffer)));

        @Override public Type<Request> type() { return TYPE; }
    }

    public record Page(Cursor cursor, List<RoomPlayerView> rows) implements CustomPacketPayload {
        public static final Type<Page> TYPE = new Type<>(Veiled.id("room_roster_page_v1"));
        public static final StreamCodec<RegistryFriendlyByteBuf, Page> CODEC = StreamCodec.of(
            (buffer, page) -> {
                writeCursor(buffer, page.cursor());
                writeRows(buffer, page.rows());
            }, buffer -> new Page(readCursor(buffer), readRows(buffer)));

        public Page { rows = List.copyOf(rows); }

        @Override public Type<Page> type() { return TYPE; }
    }

    private static Cursor readCursor(RegistryFriendlyByteBuf buffer) {
        return new Cursor(buffer.readUUID(), buffer.readVarLong(), buffer.readVarInt());
    }

    private static void writeCursor(RegistryFriendlyByteBuf buffer, Cursor cursor) {
        buffer.writeUUID(cursor.epoch());
        buffer.writeVarLong(cursor.revision());
        buffer.writeVarInt(cursor.offset());
    }

    static void writeRows(RegistryFriendlyByteBuf buffer, List<RoomPlayerView> rows) {
        buffer.writeVarInt(RoomProtocolLimits.requirePageSize(rows.size()));
        rows.forEach(row -> writePlayer(buffer, row));
    }

    static List<RoomPlayerView> readRows(RegistryFriendlyByteBuf buffer) {
        int count = RoomProtocolLimits.requirePageSize(buffer.readVarInt());
        var rows = new ArrayList<RoomPlayerView>(count);
        var identities = new HashSet<UUID>();
        for (int i = 0; i < count; i++) {
            var row = readPlayer(buffer);
            if (!identities.add(row.playerId())) throw new IllegalArgumentException("Duplicate room roster identity");
            rows.add(row);
        }
        return rows;
    }

    static void writePlayer(RegistryFriendlyByteBuf buffer, RoomPlayerView player) {
        buffer.writeUUID(player.playerId());
        buffer.writeUtf(player.name(), 64);
        buffer.writeEnum(player.state());
        buffer.writeBoolean(player.online());
        buffer.writeBoolean(player.included());
        buffer.writeEnum(player.presence());
        buffer.writeEnum(player.readiness());
        buffer.writeBoolean(player.maySetReady());
    }

    static RoomPlayerView readPlayer(RegistryFriendlyByteBuf buffer) {
        return new RoomPlayerView(buffer.readUUID(), buffer.readUtf(64), buffer.readEnum(JoinState.class),
            buffer.readBoolean(), buffer.readBoolean(), buffer.readEnum(LobbyPresence.class),
            buffer.readEnum(ReadyState.class), buffer.readBoolean());
    }
}
