package net.methanium.veiled.client.setup;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.TimeUnit;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.network.codec.setup.RoomProtocolLimits;
import net.methanium.veiled.network.payload.setup.room.RoomRosterPayload;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomView;

final class ClientRoomRoster {
    private static final int RESIDENT_PAGES = 4;
    private static final long RETRY_AFTER = TimeUnit.SECONDS.toNanos(2);
    private static final LinkedHashMap<Integer, List<RoomPlayerView>> pages = new LinkedHashMap<>(4, .75f, true);
    private static final LinkedHashMap<Integer, Long> pending = new LinkedHashMap<>(4, .75f, true);
    private static long updates;

    private ClientRoomRoster() {}

    static long updates() { return updates; }

    static List<RoomPlayerView> rows(RoomView room, int offset, int limit) {
        if (room == null || offset < 0 || offset >= room.roster().size() || limit <= 0) return List.of();
        int end = offset + Math.min(limit, room.roster().size() - offset);
        var result = new ArrayList<RoomPlayerView>(end - offset);
        for (int current = offset; current < end;) {
            int inPage = current % RoomProtocolLimits.ROSTER_PAGE_SIZE;
            int first = current - inPage;
            var rows = first == 0 ? room.players() : pages.get(first);
            if (rows == null || inPage >= rows.size()) {
                request(room, first);
                break;
            }
            int take = Math.min(end - current, rows.size() - inPage);
            result.addAll(rows.subList(inPage, inPage + take));
            current += take;
        }
        return List.copyOf(result);
    }

    private static void request(RoomView room, int offset) {
        if (offset == 0 || !ClientPlayNetworking.canSend(RoomRosterPayload.Request.TYPE)) return;
        long now = System.nanoTime();
        Long previous = pending.get(offset);
        if (previous != null && now - previous < RETRY_AFTER) return;

        var cursor = new RoomRosterPayload.Cursor(room.roomEpoch(), room.roster().revision(), offset);
        ClientPlayNetworking.send(new RoomRosterPayload.Request(cursor));
        pending.put(offset, now);
        if (pending.size() > RESIDENT_PAGES) pending.pollFirstEntry();
    }

    static void receive(RoomView room, RoomRosterPayload.Page page) {
        var cursor = page.cursor();
        if (room == null || !cursor.epoch().equals(room.roomEpoch()) || cursor.revision() != room.roster().revision()
                || !pending.containsKey(cursor.offset()) || cursor.offset() >= room.roster().size()) return;
        int expected = Math.min(RoomProtocolLimits.ROSTER_PAGE_SIZE, room.roster().size() - cursor.offset());
        if (page.rows().size() != expected) return;

        pending.remove(cursor.offset());
        if (Objects.equals(pages.put(cursor.offset(), page.rows()), page.rows())) return;
        if (pages.size() > RESIDENT_PAGES) pages.pollFirstEntry();
        updates++;
    }

    static void clear() {
        pages.clear();
        pending.clear();
        updates++;
    }
}
