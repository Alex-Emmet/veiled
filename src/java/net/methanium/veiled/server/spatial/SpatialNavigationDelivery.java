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
    private static final int MAX_PREFETCHED_FRAGMENTS = 32;
    private static final int MAX_PREFETCHED_PAGES = 8;
    private static final class Delivery extends SpatialTransfers.Recipient {
        NavigationAccessSnapshot desiredAccess;
        long desiredAccessRevision;
        long sentAccessRevision;
        net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor.CancellableSubmission<NavigationTransferData.Fragment> prefetch;
        NavigationPageDelivery pages;

        @Override void retired() {
            if (pages != null) pages.clear();
            var work = prefetch;
            prefetch = null;
            if (work == null) return;
            work.cancel();
            work.completion().thenAccept(NavigationTransferData.Fragment::close);
        }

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
        if (data.paged()) {
            int slots = MAX_PREFETCHED_PAGES - deliveries.active().stream().mapToInt(delivery ->
                delivery.pages == null ? 0 : delivery.pages.active()).sum();
            for (var delivery : deliveries.active()) {
                if (delivery.pages == null) continue;
                if (!deliveries.canPublish(delivery)) delivery.retired();
                else slots -= delivery.pages.tick(slots, () -> deliveries.canPublish(delivery));
            }
            return;
        }
        int prefetched = (int) deliveries.active().stream().filter(delivery -> delivery.prefetch != null).count();
        for (var delivery : deliveries.active()) {
            if (!deliveries.canPublish(delivery)) {
                if (delivery.prefetch != null) prefetched--;
                delivery.retired();
                scheduler.cancel(delivery);
                continue;
            }
            if (delivery.next < 0 || delivery.next == data.fragments()) continue;
            if (delivery.prefetch == null && prefetched < MAX_PREFETCHED_FRAGMENTS) {
                var work = data.prefetch(delivery.next);
                if (!work.admitted()) continue;
                delivery.prefetch = work;
                prefetched++;
            }
            var work = delivery.prefetch;
            if (work == null || !work.workerFinished().isDone()) continue;

            final NavigationTransferData.Fragment fragment;
            try {
                fragment = work.completion().join();
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Navigation fragment prefetch failed", failure);
                delivery.retired();
                delivery.next = data.fragments();
                prefetched--;
                continue;
            }
            int index = delivery.next;
            scheduler.offer(delivery, delivery.player, () -> fragment.length() + 512, () -> {
                if (deliveries.canPublish(delivery) && delivery.next == index && delivery.prefetch == work) {
                    ServerPlayNetworking.send(delivery.player, new NavigationGraphFragmentPayload(context.id().value(),
                        delivery.sequence, data.hash(), index, fragment.bytes()));
                    fragment.close();
                    delivery.next++;
                    delivery.prefetch = null;
                }
                return false;
            });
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
                var manifest = data.paged() ? new NavigationManifestPayload(context.id().value(), delivery.sequence,
                    context.dimension(), data.metadata().artifactRevision(), data.hash(), 0, 0, data.pageHeader())
                    : new NavigationManifestPayload(context.id().value(), delivery.sequence,
                        context.dimension(), data.metadata().artifactRevision(), data.hash(), data.length(), data.fragments());
                ServerPlayNetworking.send(delivery.player, manifest);
                delivery.manifestSent = true;
            }
            long revision = delivery.desiredAccessRevision;
            if (delivery.sentAccessRevision != revision) {
                publishAccess(delivery, access, revision);
                delivery.sentAccessRevision = revision;
            }
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Navigation manifest or access delivery failed", failure);
        }
    }

    private void publishAccess(Delivery delivery, NavigationAccessSnapshot access, long revision) {
        if (!data.paged()) {
            ServerPlayNetworking.send(delivery.player, new NavigationAccessPayload(context.id().value(), delivery.sequence,
                data.hash(), revision, access.permitted(), access.blockedPortals()));
            return;
        }

        var positions = access.blockedPositions().stream().sorted().toList();
        int size = NavigationAccessPayload.POSITIONS_PER_PART;
        int parts = Math.max(1, Math.ceilDiv(positions.size(), size));
        for (int index = 0; index < parts; index++) {
            int from = index * size;
            var part = Set.copyOf(positions.subList(from, from + Math.min(size, positions.size() - from)));
            ServerPlayNetworking.send(delivery.player, new NavigationAccessPayload(context.id().value(), delivery.sequence,
                data.hash(), revision, access.permitted(), Set.of(), index, parts, part));
        }
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash) {
        request(player, id, sequence, hash, new NavigationTransferAddress(-1));
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash, NavigationTransferAddress address) {
        long page = address.value();
        if (data == null || !data.hash().equals(hash) || data.paged() != (page != -1) || page < -1 && !data.hasPaths()) return;
        if (page >= 0 && data.sharded() != (address.physical() != null)) return;
        if (page < -1 && data.sharded() != (address.road() != null)) return;
        if (page == -1) {
            deliveries.request(player, id, sequence, data.fragments());
            return;
        }
        var recipient = deliveries.requestRecipient(player, id, sequence);
        if (recipient == null) return;
        if (recipient.pages == null) recipient.pages = new NavigationPageDelivery(
            ServerRuntime.get(server).assetSendScheduler(), data, context, recipient);
        recipient.pages.request(address);
    }
    public void forget(UUID player) { deliveries.forget(player); }
    public void forget(ServerPlayer player) { deliveries.forget(player); }
}
