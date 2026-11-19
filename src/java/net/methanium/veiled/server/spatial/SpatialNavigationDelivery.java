package net.methanium.veiled.server.spatial;

import java.util.*;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.infrastructure.navigation.geometry.*;
import net.methanium.veiled.infrastructure.navigation.compilation.*;
import net.methanium.veiled.infrastructure.navigation.graph.*;
import net.methanium.veiled.infrastructure.navigation.search.*;
import net.methanium.veiled.infrastructure.navigation.runtime.*;
import net.methanium.veiled.infrastructure.navigation.storage.*;
import net.methanium.veiled.network.codec.cartography.*;
import net.methanium.veiled.network.codec.common.*;
import net.methanium.veiled.network.codec.gameplay.*;
import net.methanium.veiled.network.codec.reference.*;
import net.methanium.veiled.network.codec.setup.*;
import net.methanium.veiled.network.payload.gameplay.action.*;
import net.methanium.veiled.network.payload.gameplay.feedback.*;
import net.methanium.veiled.network.payload.gameplay.meeting.*;
import net.methanium.veiled.network.payload.gameplay.shop.*;
import net.methanium.veiled.network.payload.gameplay.spatial.*;
import net.methanium.veiled.network.payload.setup.map.*;
import net.methanium.veiled.network.payload.setup.room.*;
import net.methanium.veiled.network.payload.setup.roster.*;
import net.methanium.veiled.network.payload.setup.settings.*;
import net.methanium.veiled.network.payload.setup.snapshot.*;
import net.methanium.veiled.network.projection.gameplay.*;
import net.methanium.veiled.network.projection.reference.*;
import net.methanium.veiled.network.receiver.documents.*;
import net.methanium.veiled.network.receiver.gameplay.*;
import net.methanium.veiled.network.receiver.inventory.*;
import net.methanium.veiled.network.receiver.mapeditor.*;
import net.methanium.veiled.network.receiver.photography.*;
import net.methanium.veiled.network.receiver.setup.*;
import net.methanium.veiled.network.receiver.spatial.*;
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
        if (data == null) return;
        var scheduler = net.methanium.veiled.server.ServerRuntime.get(server).assetSendScheduler();
        for (var delivery : deliveries.values()) {
            if (delivery.next < 0 || delivery.next == data.fragments()) continue;
            scheduler.offer(delivery, delivery.player, () -> data.fragmentLength(delivery.next) + 512, () -> {
                if (deliveries.get(delivery.player.getUUID()) != delivery || !contexts.matches(delivery.player, context.id(), delivery.sequence)) return false;
                ServerPlayNetworking.send(delivery.player, new NavigationGraphFragmentPayload(context.id().value(), delivery.sequence,
                    data.hash(), delivery.next, data.fragment(delivery.next)));
                return ++delivery.next < data.fragments();
            }, data::retain);
        }
    }
    public void request(ServerPlayer player, UUID id, long sequence, String hash) {
        var delivery = deliveries.get(player.getUUID());
        if (data == null || delivery == null || delivery.player != player || !context.id().value().equals(id)
                || !contexts.matches(player, context.id(), sequence) || delivery.sequence != sequence || !data.hash().equals(hash)
                || server.getTickCount() < delivery.retryAfter || delivery.next >= 0 && delivery.next < data.fragments()) return;
        delivery.next = 0; delivery.retryAfter = server.getTickCount() + 100L;
    }
    public void forget(UUID player) {
        var delivery = deliveries.remove(player);
        if (delivery != null) net.methanium.veiled.server.ServerRuntime.get(server).assetSendScheduler().cancel(delivery);
    }
}
