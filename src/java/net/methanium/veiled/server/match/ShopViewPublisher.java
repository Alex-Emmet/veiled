package net.methanium.veiled.server.match;

import net.methanium.veiled.server.item.physical.*;

import net.methanium.veiled.game.session.state.*;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.network.receiver.gameplay.ShopNetworking;
import net.methanium.veiled.network.payload.gameplay.shop.ShopViewPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.item.physical.MatchPhysicalAccess;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class ShopViewPublisher {
    public record Content(boolean available, int coins, int day, List<ShopViewPayload.Offer> offers, List<ShopViewPayload.Order> orders) {
        public Content { offers = List.copyOf(offers); orders = List.copyOf(orders); }
    }
    private record Inputs(boolean available, boolean mutationsAllowed, int day, int coins, long orders) {}
    private record Prepared(Inputs inputs, Content content, long revision) {}
    private record Delivery(ServerPlayer connection, long revision) {}
    private final Map<UUID, Prepared> current = new HashMap<>();
    private final Map<UUID, Delivery> delivered = new HashMap<>();

    private Prepared prepare(GameSession session, ServerPlayer player, boolean revoke) {
        var manager = ServerRuntime.get(player.level().getServer());
        boolean available = !revoke && manager.session() == session && session.findPlayer(player.getUUID()) != null;
        boolean mutationsAllowed = available && session.playerActions().shopMutationsAllowed(player.getUUID(), MatchPhysicalAccess.canShop(manager, session, player));
        var inputs = new Inputs(available, mutationsAllowed, session.round(), available ? session.shop().balance(player.getUUID()) : 0,
            available ? session.shop().revision(player.getUUID()) : 0);
        var previous = current.get(player.getUUID());
        if (previous != null && previous.inputs().equals(inputs)) return previous;
        var content = available ? ShopNetworking.project(session, player.getUUID()) : new Content(false, 0, session.round(), List.of(), List.of());
        long revision = previous == null ? 0 : previous.revision() + (previous.content().equals(content) && previous.inputs().mutationsAllowed() == mutationsAllowed ? 0 : 1);
        var prepared = new Prepared(inputs, content, revision);
        current.put(player.getUUID(), prepared);
        return prepared;
    }
    public void send(GameSession session, ServerPlayer player, UUID requestId) {
        send(session, player, requestId, prepare(session, player, false));
    }
    private void send(GameSession session, ServerPlayer player, UUID requestId, Prepared prepared) {
        var content = prepared.content();
        ServerPlayNetworking.send(player, new ShopViewPayload(session.matchId().value(), requestId, prepared.revision(), content.available(), prepared.inputs().mutationsAllowed(),
            content.coins(), content.day(), content.offers(), content.orders()));
        delivered.put(player.getUUID(), new Delivery(player, prepared.revision()));
    }
    public void tick(GameSession session, MinecraftServer server) {
        var online = new HashSet<UUID>();
        for (var participant : session.players()) {
            var player = server.getPlayerList().getPlayer(participant.id());
            if (player == null) continue;
            online.add(player.getUUID());
            var prepared = prepare(session, player, false);
            var delivery = delivered.get(player.getUUID());
            if (delivery != null && delivery.connection() == player && delivery.revision() == prepared.revision()) continue;
            try { send(session, player, new UUID(0, 0), prepared); }
            catch (RuntimeException failure) { net.methanium.veiled.Veiled.LOGGER.warn("Shop projection delivery failed for {}", player.getUUID(), failure); }
        }
        delivered.keySet().retainAll(online);
    }
    public void revoke(GameSession session, MinecraftServer server) {
        for (var id : List.copyOf(delivered.keySet())) {
            var player = server.getPlayerList().getPlayer(id);
            if (player != null) send(session, player, new UUID(0, 0), prepare(session, player, true));
        }
        current.clear(); delivered.clear();
    }
}
