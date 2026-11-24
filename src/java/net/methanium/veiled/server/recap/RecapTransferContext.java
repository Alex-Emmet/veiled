package net.methanium.veiled.server.recap;

import net.methanium.veiled.server.presentation.MatchPacketSender;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

record RecapTransferContext(MinecraftServer server, MatchRecapArchive archive,
        AssetSendScheduler assets, MatchPacketSender packets) {
    record Recipient(ServerPlayer player, Object connection, MatchRecapArchive.Entry entry) {
        Recipient(ServerPlayer player, MatchRecapArchive.Entry entry) {
            this(player, player.connection, entry);
        }
    }

    boolean connected(Recipient recipient) {
        var player = recipient.player();
        return server.getPlayerList().getPlayer(player.getUUID()) == player && player.connection == recipient.connection();
    }

    boolean authorized(Recipient recipient) {
        var entry = recipient.entry();
        return archive.find(entry.key(), recipient.player().getUUID()) == entry;
    }
}
