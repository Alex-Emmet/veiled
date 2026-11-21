package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomStage;

record RoomPlayerStatus(String presence, String participation, String readiness) {
    static RoomPlayerStatus from(RoomPlayerView player, RoomStage stage) {
        String readiness = !player.included() ? "not_required"
            : !player.online() ? "offline"
            : stage == RoomStage.PREPARING ? "preparing"
            : stage == RoomStage.RETURNING ? "returning"
            : stage != RoomStage.WAITING ? "transition"
            : player.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.UNAVAILABLE ? "placement_pending"
            : player.readiness() == net.methanium.veiled.network.view.setup.room.ReadyState.READY ? "ready" : "not_ready";
        return new RoomPlayerStatus(player.online() ? "online" : "offline",
            player.included() ? "included" : "sitting_out", readiness);
    }
}
