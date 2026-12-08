package net.methanium.veiled.fixtures;

import com.mojang.authlib.GameProfile;
import io.netty.channel.embedded.EmbeddedChannel;
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;

public record LobbyTestConnection(MinecraftServer server, ServerPlayer player, Connection connection,
        EmbeddedChannel channel) implements AutoCloseable {
    public static LobbyTestConnection replace(ServerPlayer previous) {
        var server = previous.level().getServer();
        server.getPlayerList().remove(previous);
        return join(server, previous.getGameProfile());
    }

    public static LobbyTestConnection join(MinecraftServer server, GameProfile profile) {
        var cookie = CommonListenerCookie.createInitial(profile, false);
        var player = new ServerPlayer(server, server.overworld(), profile, cookie.clientInformation());
        var connection = new Connection(PacketFlow.SERVERBOUND);
        var joined = new LobbyTestConnection(server, player, connection, new EmbeddedChannel(connection));
        try {
            server.getPlayerList().placeNewPlayer(connection, player, cookie);
            ServerRuntime.get(server).participantNetwork().join(player, connection);
            return joined;
        } catch (RuntimeException | Error failure) {
            try {
                joined.close();
            } catch (RuntimeException cleanup) {
                failure.addSuppressed(cleanup);
            }
            throw failure;
        }
    }

    @Override public void close() {
        ServerRuntime.get(server).participantNetwork().disconnect(player.getUUID(), connection);
        var current = server.getPlayerList().getPlayer(player.getUUID());
        if (current != null && current.connection == player.connection) server.getPlayerList().remove(current);
        channel.finishAndReleaseAll();
    }
}
