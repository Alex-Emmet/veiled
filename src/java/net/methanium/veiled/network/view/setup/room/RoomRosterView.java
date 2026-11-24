package net.methanium.veiled.network.view.setup.room;

import java.util.List;

public record RoomRosterView(long revision, int size, int online, int unready, int offlineReservations,
        RoomPlayerView own) {
    public RoomRosterView {
        if (revision < 0 || size < 0 || online < 0 || online > size || unready < 0 || unready > online
                || offlineReservations < 0 || offlineReservations > size - online || size == 0 && own != null) {
            throw new IllegalArgumentException("Invalid room roster summary");
        }
    }

    public static RoomRosterView summarize(long revision, List<RoomPlayerView> rows) {
        int online = 0;
        int unready = 0;
        int offline = 0;
        for (var row : rows) {
            if (row.online()) {
                online++;
                if (row.included() && row.readiness() != ReadyState.READY) unready++;
            } else if (row.included()) {
                offline++;
            }
        }
        return new RoomRosterView(revision, rows.size(), online, unready, offline, null);
    }

    public RoomRosterView forViewer(RoomPlayerView row) {
        return new RoomRosterView(revision, size, online, unready, offlineReservations, row);
    }
}
