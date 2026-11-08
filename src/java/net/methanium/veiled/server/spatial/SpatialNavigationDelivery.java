package net.methanium.veiled.server.spatial;

import java.util.*;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.navigation.*;
import net.methanium.veiled.network.payload.gameplay.*;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SpatialNavigationDelivery {
    private static final class Delivery {
        final ServerPlayer player;
        final long sequence;
        int next = -1;
        long retryAfter;
        NavigationAccessSnapshot access;
        Delivery(ServerPlayer player, long sequence) { this.player = player; this.sequence = sequence; }
    }
    private final MinecraftServer server;
    private final PlayerSpatialContexts contexts;
    private final SpatialContextView context;
    private final NavigationTransferData data;
    private final Map<UUID, Delivery> deliveries = new LinkedHashMap<>();
    private int rotation;
    private long accessRevision;
    public SpatialNavigationDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, NavigationTransferData data) {
        this.server = server; this.contexts = contexts; this.context = context; this.data = data;
    }
    public void tick(Collection<ServerPlayer> recipients, Function<ServerPlayer, NavigationAccessSnapshot> policy) {
        var online = new HashSet<UUID>();
        for (var player : recipients) {
            if (!player.level().dimension().identifier().toString().equals(context.dimension())) continue;
            online.add(player.getUUID());
            long sequence = contexts.attach(player, context).contextSequence();
            if (data == null) continue;
            var delivery = deliveries.get(player.getUUID());
            if (delivery == null || delivery.player != player || delivery.sequence != sequence) {
                delivery = new Delivery(player, sequence); deliveries.put(player.getUUID(), delivery);
                ServerPlayNetworking.send(player, new NavigationManifestPayload(context.id().value(), sequence, context.dimension(),
                    data.graph().revision(), data.hash(), data.length(), data.fragments()));
            }
            var access = policy.apply(player);
            if (!access.equals(delivery.access)) {
                delivery.access = access;
                ServerPlayNetworking.send(player, new NavigationAccessPayload(context.id().value(), sequence, data.hash(),
                    ++accessRevision, access.permitted(), access.blockedPortals()));
            }
        }
        deliveries.keySet().retainAll(online);
        if (data == null || deliveries.isEmpty()) return;
        var active = List.copyOf(deliveries.values());
        int budget = 16, first = Math.floorMod(rotation++, active.size());
        for (int round = 0; round < 4 && budget > 0; round++) for (int i = 0; i < active.size() && budget > 0; i++) {
            var delivery = active.get((first + i) % active.size());
            if (delivery.next < 0 || delivery.next == data.fragments()) continue;
            ServerPlayNetworking.send(delivery.player, new NavigationGraphFragmentPayload(context.id().value(), delivery.sequence,
                data.hash(), delivery.next, data.fragment(delivery.next)));
            delivery.next++; budget--;
        }
    }
    public void request(ServerPlayer player, UUID id, long sequence, String hash) {
        var delivery = deliveries.get(player.getUUID());
        if (data == null || delivery == null || delivery.player != player || !context.id().value().equals(id)
                || !contexts.matches(player, context.id(), sequence) || delivery.sequence != sequence || !data.hash().equals(hash)
                || server.getTickCount() < delivery.retryAfter || delivery.next >= 0 && delivery.next < data.fragments()) return;
        delivery.next = 0; delivery.retryAfter = server.getTickCount() + 100L;
    }
    public void forget(UUID player) { deliveries.remove(player); }
}
