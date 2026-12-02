package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.WaitingMode;

record RoomPlayerStatus(String presence, String participation, String readiness) {
    static RoomPlayerStatus from(RoomPlayerView player, RoomStage stage, WaitingMode mode) {
        String readiness = !player.online() ? "offline"
            : stage == RoomStage.PREPARING ? "preparing"
            : stage == RoomStage.RETURNING ? "returning"
            : stage != RoomStage.WAITING ? "transition"
            : switch (player.presence()) {
                case RECOVERY -> "recovery";
                case TRANSITIONING -> "placement_pending";
                case PRIVATE_WAITING -> {
                    if (mode != WaitingMode.PRIVATE_ROOM || !player.included()) yield "not_required";
                    yield switch (player.readiness()) {
                        case READY -> "ready";
                        case NOT_READY -> "not_ready";
                        case UNAVAILABLE -> "not_required";
                    };
                }
                default -> "not_required";
            };
        return new RoomPlayerStatus(player.online() ? "online" : "offline",
            player.included() ? "included" : "sitting_out", readiness);
    }
}
