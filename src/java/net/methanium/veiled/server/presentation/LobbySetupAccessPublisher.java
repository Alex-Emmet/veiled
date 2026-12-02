package net.methanium.veiled.server.presentation;

import net.methanium.veiled.server.*;

import java.util.HashMap;
import java.util.Map;
import java.util.UUID;
import java.util.function.Consumer;
import java.util.function.Predicate;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class LobbySetupAccessPublisher {
    private static final long ACCESS_REFRESH_TICKS = 100L;
    private static final long ACCESS_RETRY_TICKS = 20L;
    private record ClientAccess(boolean setupAllowed, boolean inventoryRestricted) {}
    private record ClientAccessDelivery(ClientAccess state, long sentTick) {}
    private final Map<UUID, ClientAccessDelivery> lobbySetupAccess = new HashMap<>();
    private final Map<UUID, Long> lobbyAccessRetryAfter = new HashMap<>();
    private final MinecraftServer server;
    private final Consumer<ServerPlayer> publishRoom;
    private final Predicate<ServerPlayer> canOpenLobbySetup;
    private final Predicate<ServerPlayer> inventoryRestricted;
    private final MatchPacketSender send;

    public LobbySetupAccessPublisher(MinecraftServer server, Consumer<ServerPlayer> publishRoom,
            Predicate<ServerPlayer> canOpenLobbySetup, Predicate<ServerPlayer> inventoryRestricted, MatchPacketSender send) {
        this.server = server;
        this.publishRoom = publishRoom;
        this.canOpenLobbySetup = canOpenLobbySetup;
        this.inventoryRestricted = inventoryRestricted;
        this.send = send;
    }

    public void publish() {
        long tick = server.getTickCount();
        var online = new java.util.HashSet<UUID>();
        for (ServerPlayer player : server.getPlayerList().getPlayers()) {
            UUID id = player.getUUID();
            online.add(id);
            try { publishRoom.accept(player); }
            catch (RuntimeException failure) { continue; }
            ClientAccess current = new ClientAccess(canOpenLobbySetup.test(player), inventoryRestricted.test(player));
            ClientAccessDelivery delivered = lobbySetupAccess.get(id);
            boolean changed = delivered == null || !current.equals(delivered.state());
            boolean refreshDue = delivered == null || tick - delivered.sentTick() >= ACCESS_REFRESH_TICKS;
            if (!changed && !refreshDue) continue;
            if (tick < lobbyAccessRetryAfter.getOrDefault(id, Long.MIN_VALUE)) continue;
            try {
                send.send(player, new net.methanium.veiled.network.payload.setup.room.LobbySetupAccessPayload(
                    current.setupAllowed(), current.inventoryRestricted()));
                lobbySetupAccess.put(id, new ClientAccessDelivery(current, tick));
                lobbyAccessRetryAfter.remove(id);
            } catch (RuntimeException failure) {
                lobbyAccessRetryAfter.put(id, tick + ACCESS_RETRY_TICKS);
                net.methanium.veiled.Veiled.LOGGER.warn("Could not publish lobby setup access to player {}", id, failure);
            }
        }
        lobbySetupAccess.keySet().retainAll(online);
        lobbyAccessRetryAfter.keySet().retainAll(online);
    }

    public void disconnected(UUID playerId) {
        lobbySetupAccess.remove(playerId);
        lobbyAccessRetryAfter.remove(playerId);
    }
}
