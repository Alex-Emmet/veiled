package net.methanium.veiled.client.screen.setup.room;

import java.util.List;
import net.methanium.veiled.network.view.setup.room.ReadyState;
import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomView;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.network.chat.Component;

public final class RoomStartReview {
    private RoomStartReview() {}

    public static Component message(RoomView room) {
        if (room == null || room.mode() != WaitingMode.PRIVATE_ROOM) return null;
        var roster = room.roster();
        if (roster.unready() == 0 && roster.offlineReservations() == 0) return null;
        if (room.players().size() < roster.size()) {
            return Component.translatable("screen.veiled.room.start_review_counts", roster.unready(), roster.offlineReservations());
        }
        var unready = room.players().stream().filter(row -> row.included() && row.online() && row.readiness() != ReadyState.READY)
            .map(RoomPlayerView::name).toList();
        var offline = room.players().stream().filter(row -> row.included() && !row.online()).map(RoomPlayerView::name).toList();
        return Component.translatable("screen.veiled.room.start_review", names(unready), names(offline));
    }

    private static Component names(List<String> names) {
        return names.isEmpty() ? Component.translatable("command.veiled.none") : Component.literal(String.join(", ", names));
    }
}
