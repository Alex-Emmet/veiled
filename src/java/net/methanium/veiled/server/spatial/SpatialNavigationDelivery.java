package net.methanium.veiled.server.spatial;

import java.util.*;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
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
import net.methanium.veiled.server.ServerRuntime;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SpatialNavigationDelivery {
    private static final class Delivery extends SpatialTransfers.Recipient {
        NavigationAccessSnapshot desiredAccess;
        long desiredAccessRevision;
        long sentAccessRevision;
        Delivery(ServerPlayer player, long sequence) { super(player, sequence); }
    }
    private final MinecraftServer server;
    private final SpatialContextView context;
    private final NavigationTransferData data;
    private final SpatialTransfers<Delivery> deliveries;
    private long accessRevision;
    public SpatialNavigationDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, NavigationTransferData data) {
        this.server = server; this.context = context; this.data = data;
        deliveries = new SpatialTransfers<>(server, contexts, context, Delivery::new);
    }
    public void tick(Collection<ServerPlayer> recipients, Function<ServerPlayer, NavigationAccessSnapshot> policy) {
        deliveries.update(recipients, data != null, delivery -> publish(delivery, policy.apply(delivery.player)));
        if (data == null) return;
        var scheduler = ServerRuntime.get(server).assetSendScheduler();
        for (var delivery : deliveries.active()) {
            if (delivery.next < 0 || delivery.next == data.fragments()) continue;
            scheduler.offer(delivery, delivery.player, () -> data.fragmentLength(delivery.next) + 512, () -> {
                if (!deliveries.canPublish(delivery)) return false;
                ServerPlayNetworking.send(delivery.player, new NavigationGraphFragmentPayload(context.id().value(), delivery.sequence,
                    data.hash(), delivery.next, data.fragment(delivery.next)));
                return ++delivery.next < data.fragments();
            }, data::retain);
        }
    }
    private void publish(Delivery delivery, NavigationAccessSnapshot access) {
        if (!access.equals(delivery.desiredAccess)) {
            delivery.desiredAccess = access;
            delivery.desiredAccessRevision = ++accessRevision;
        }
        if (!deliveries.canPublish(delivery)) return;
        try {
            if (!delivery.manifestSent) {
                ServerPlayNetworking.send(delivery.player, new NavigationManifestPayload(context.id().value(), delivery.sequence,
                    context.dimension(), data.graph().revision(), data.hash(), data.length(), data.fragments()));
                delivery.manifestSent = true;
            }
            long revision = delivery.desiredAccessRevision;
            if (delivery.sentAccessRevision != revision) {
                ServerPlayNetworking.send(delivery.player, new NavigationAccessPayload(context.id().value(), delivery.sequence,
                    data.hash(), revision, access.permitted(), access.blockedPortals()));
                delivery.sentAccessRevision = revision;
            }
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Navigation manifest or access delivery failed", failure);
        }
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash) {
        if (data != null && data.hash().equals(hash)) deliveries.request(player, id, sequence, data.fragments());
    }
    public void forget(UUID player) { deliveries.forget(player); }
    public void forget(ServerPlayer player) { deliveries.forget(player); }
}
