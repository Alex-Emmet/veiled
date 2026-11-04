package net.methanium.veiled.server.match;

import java.util.*;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.navigation.NavigationTransferData;
import net.methanium.veiled.network.payload.cartography.*;
import net.methanium.veiled.network.payload.documents.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.network.payload.inventory.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.payload.photography.*;
import net.methanium.veiled.network.payload.setup.*;
import net.minecraft.server.level.ServerPlayer;

/** Server-owned artifact delivery and guidance policy. No route searches run here. */
public final class MatchNavigation {
    private static final class Delivery {
        final ServerPlayer player;
        int next = -1;
        long retryAfter;
        net.methanium.veiled.navigation.NavigationAccessSnapshot access;
        Delivery(ServerPlayer player) { this.player = player; }
    }
    private final MinecraftMatchHost host;
    private final GameSession session;
    private final NavigationTransferData data;
    private final NavigationAccessProjector projector;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private int rotation;
    private long revision;
    public MatchNavigation(MinecraftMatchHost host, GameSession session, NavigationTransferData data) {
        this.host = host; this.session = session; this.data = data;
        projector = new NavigationAccessProjector(pos ->
            net.methanium.veiled.acoustic.access.MatchPortalStateController.isNightLocked(host.runtimeLevel(), pos));
    }
    public void tick() {
        if (data == null) return; // Older published maps remain playable without guidance.
        var online = new HashSet<UUID>();
        for (var participant : session.players()) {
            var player = host.player(participant.id());
            if (player == null || player.level() != host.runtimeLevel()) continue;
            online.add(participant.id());
            var delivery = deliveries.get(participant.id());
            if (delivery == null || delivery.player != player) {
                delivery = new Delivery(player); deliveries.put(participant.id(), delivery);
                ServerPlayNetworking.send(player, new NavigationManifestPayload(session.matchId().value(), host.runtimeWorldId(),
                    data.graph().revision(), data.hash(), data.length(), data.fragments()));
            }
            var projected = projector.forPlayer(session, participant.id(), data.graph(), 0);
            if (!projected.equals(delivery.access)) {
                delivery.access = projected;
                ServerPlayNetworking.send(player, new NavigationAccessPayload(session.matchId().value(), ++revision,
                    projected.permitted(), projected.blockedPortals()));
            }
        }
        deliveries.keySet().retainAll(online);
        var active = List.copyOf(deliveries.values());
        if (active.isEmpty()) return;
        int budget = 16;
        int first = Math.floorMod(rotation++, active.size());
        for (int round = 0; round < 4 && budget > 0; round++) for (int i = 0; i < active.size() && budget > 0; i++) {
            var delivery = active.get((first + i) % active.size());
            if (delivery.next < 0 || delivery.next == data.fragments()) continue;
            ServerPlayNetworking.send(delivery.player, new NavigationGraphFragmentPayload(session.matchId().value(),
                data.hash(), delivery.next, data.fragment(delivery.next)));
            delivery.next++; budget--;
        }
    }
    public void request(UUID player, UUID match, String hash) {
        var delivery = deliveries.get(player);
        if (data == null || delivery == null || !session.matchId().value().equals(match) || !data.hash().equals(hash)
                || session.currentTick() < delivery.retryAfter || delivery.next >= 0 && delivery.next < data.fragments()) return;
        delivery.next = 0;
        delivery.retryAfter = session.currentTick() + 100;
    }
    public void forget(UUID player) { deliveries.remove(player); }
}
