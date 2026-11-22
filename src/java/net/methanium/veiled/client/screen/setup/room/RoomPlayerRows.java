package net.methanium.veiled.client.screen.setup.room;

import net.methanium.veiled.network.view.setup.room.RoomPlayerView;
import net.methanium.veiled.network.view.setup.room.RoomStage;
import net.methanium.veiled.network.view.setup.room.WaitingMode;
import net.minecraft.client.gui.Font;
import net.minecraft.network.chat.Component;

final class RoomPlayerRows {
    private RoomPlayerRows() {}
    static Component label(RoomPlayerView player, RoomStage stage, WaitingMode mode) {
        var status = RoomPlayerStatus.from(player, stage, mode);
        return Component.literal(player.name() + " · ")
            .append(Component.translatable("screen.veiled.room.presence." + status.presence())).append(" · ")
            .append(Component.translatable("screen.veiled.room.membership." + status.participation())).append(" · ")
            .append(Component.translatable("screen.veiled.room.readiness." + status.readiness()));
    }
    static int labelHeight(Font font, RoomPlayerView player, RoomStage stage, WaitingMode mode, int width) {
        return Math.max(20, font.split(label(player, stage, mode), Math.max(1, width - 8)).size() * (font.lineHeight + 2) + 4);
    }
    static int rowHeight(Font font, RoomPlayerView player, RoomStage stage, WaitingMode mode, int width) {
        return labelHeight(font, player, stage, mode, width) + 28;
    }
}
