package net.methanium.veiled.server.spatial;

import java.util.Collection;
import java.util.HashMap;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Function;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationAccessSnapshot;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationAccessPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationManifestPayload;
import net.methanium.veiled.server.ServerRuntime;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.SpatialContextView;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

public final class SpatialNavigationDelivery {
    private static final int MAX_PREFETCHED_FRAGMENTS = 32;
    private static final int MAX_PREFETCHED_PAGES = 8;
    private static final int MAX_PREFETCHED_PRELOAD_PAGES = 4;
    private static final class AccessProjection {
        final NavigationAccessSnapshot source;
        int recipients;
        boolean failed;
        WorldIoExecutor.CancellableSubmission<List<Set<BlockPos>>> work;
        List<Set<BlockPos>> parts;

        AccessProjection(NavigationAccessSnapshot source) { this.source = source; }
    }

    private static final class AccessSend {
        final AccessProjection projection;
        final long revision;
        int next;

        AccessSend(AccessProjection projection, long revision) {
            this.projection = projection;
            this.revision = revision;
        }
    }

    private final class Delivery extends SpatialTransfers.Recipient {
        NavigationAccessSnapshot desiredAccess;
        long desiredAccessRevision;
        long sentAccessRevision;
        final Object accessKey = new Object();
        AccessProjection projection;
        AccessSend accessSend;
        int bulkStart;
        WorldIoExecutor.CancellableSubmission<NavigationTransferData.Fragment> prefetch;
        NavigationPageDelivery pages;

        @Override void retired() {
            releaseAccess(this);
            desiredAccess = null;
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
    private final HashMap<NavigationAccessSnapshot, AccessProjection> projections = new HashMap<>();
    private final AtomicInteger pageReads = new AtomicInteger();
    private final AtomicInteger preloadReads = new AtomicInteger();
    private int pageTurn;
    private int preloadTurn;
    private long accessRevision;
    private AccessProjection lastProjection;
    public SpatialNavigationDelivery(MinecraftServer server, PlayerSpatialContexts contexts, SpatialContextView context, NavigationTransferData data) {
        this.server = server; this.context = context; this.data = data;
        deliveries = new SpatialTransfers<>(server, contexts, context, Delivery::new);
    }
    public void tick(Collection<ServerPlayer> recipients, Function<ServerPlayer, NavigationAccessSnapshot> policy) {
        deliveries.update(recipients, data != null, delivery -> publish(delivery, policy.apply(delivery.player)));
        if (data == null) return;
        var scheduler = ServerRuntime.get(server).assetSendScheduler();
        if (data.paged()) {
            projections.values().forEach(this::prepareAccess);
            var active = List.copyOf(deliveries.active());
            for (var delivery : active) {
                offerAccess(delivery, scheduler);
                if (delivery.pages == null) continue;
                if (!deliveries.canPublish(delivery)) delivery.retired();
                else delivery.pages.tick(() -> deliveries.canPublish(delivery));
            }
            admitPageReads(active, false);
            admitPageReads(active, true);
            return;
        }
        if (!data.wholeAvailable()) return;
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
                var work = data.prefetch(delivery.next, AssetSendScheduler.MAX_PEER_PER_TICK);
                if (!work.admitted()) continue;
                delivery.bulkStart = delivery.next;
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
            int count = Math.ceilDiv(fragment.length(), NavigationTransferData.FRAGMENT_BYTES);
            scheduler.offer(delivery, delivery.player, () -> NavigationTransferData.FRAGMENT_BYTES + 512, sender -> {
                if (!deliveries.canPublish(delivery) || delivery.prefetch != work) return false;
                int index = delivery.next;
                sender.send(new NavigationGraphFragmentPayload(context.id().value(),
                    delivery.sequence, data.hash(), index, fragment.fragment(index - delivery.bulkStart)));
                if (++delivery.next < delivery.bulkStart + count) return true;
                fragment.close();
                delivery.prefetch = null;
                return false;
            });
        }
    }

    private void admitPageReads(List<Delivery> deliveriesInOrder, boolean preload) {
        int peers = deliveriesInOrder.size();
        if (peers == 0) return;
        var activeReads = preload ? preloadReads : pageReads;
        int limit = preload ? MAX_PREFETCHED_PRELOAD_PAGES : MAX_PREFETCHED_PAGES;
        int next = (preload ? preloadTurn : pageTurn) % peers;
        int idle = 0;
        while (idle < peers && activeReads.get() < limit) {
            var delivery = deliveriesInOrder.get(next);
            next = (next + 1) % peers;
            if (delivery.pages == null || !deliveries.canPublish(delivery)) {
                idle++;
                continue;
            }
            var outcome = delivery.pages.admit(preload);
            if (outcome == NavigationPageDelivery.Admission.BUSY) break;
            if (outcome == NavigationPageDelivery.Admission.EMPTY) idle++;
            else {
                activeReads.incrementAndGet();
                idle = 0;
            }
        }
        if (preload) preloadTurn = next;
        else pageTurn = next;
    }

    private void publish(Delivery delivery, NavigationAccessSnapshot access) {
        if (!deliveries.canPublish(delivery)) {
            releaseAccess(delivery);
            delivery.desiredAccess = null;
            return;
        }
        if (!access.equals(delivery.desiredAccess)) {
            releaseAccess(delivery);
            delivery.desiredAccess = access;
            delivery.desiredAccessRevision = ++accessRevision;
            if (data.paged()) {
                if (lastProjection == null || lastProjection.source != access)
                    lastProjection = projections.computeIfAbsent(access, AccessProjection::new);
                delivery.projection = lastProjection;
                delivery.projection.recipients++;
            }
        }
        try {
            if (!delivery.manifestSent) {
                var manifest = data.paged() ? new NavigationManifestPayload(context.id().value(), delivery.sequence,
                    context.dimension(), data.metadata().artifactRevision(), data.hash(),
                    data.metadata().encodedBytes(), 0, data.pageHeader())
                    : new NavigationManifestPayload(context.id().value(), delivery.sequence,
                        context.dimension(), data.metadata().artifactRevision(), data.hash(), data.length(), data.fragments());
                ServerPlayNetworking.send(delivery.player, manifest);
                delivery.manifestSent = true;
            }
            long revision = delivery.desiredAccessRevision;
            if (!data.paged() && delivery.sentAccessRevision != revision) {
                ServerPlayNetworking.send(delivery.player, new NavigationAccessPayload(context.id().value(), delivery.sequence,
                    data.hash(), revision, access.permitted(), access.blockedPortals()));
                delivery.sentAccessRevision = revision;
            }
        } catch (RuntimeException failure) {
            Veiled.LOGGER.debug("Navigation manifest or access delivery failed", failure);
        }
    }

    private void prepareAccess(AccessProjection projection) {
        if (projection.parts != null || projection.failed) return;
        if (projection.work == null) {
            var work = data.prepareAccess(projection.source, NavigationAccessPayload.POSITIONS_PER_PART);
            if (work.admitted()) projection.work = work;
            else return;
        }
        if (!projection.work.workerFinished().isDone()) return;

        try {
            projection.parts = projection.work.completion().join();
        } catch (RuntimeException failure) {
            projection.failed = true;
            Veiled.LOGGER.debug("Navigation access preparation failed", failure);
        }
        projection.work = null;
    }

    private void offerAccess(Delivery delivery, AssetSendScheduler scheduler) {
        var projection = delivery.projection;
        if (!delivery.manifestSent || !deliveries.canPublish(delivery) || projection == null || projection.parts == null
                || delivery.sentAccessRevision == delivery.desiredAccessRevision) return;

        if (delivery.accessSend == null) delivery.accessSend = new AccessSend(projection, delivery.desiredAccessRevision);
        var send = delivery.accessSend;
        var parts = send.projection.parts;
        scheduler.offer(delivery.accessKey, delivery.player, () -> NavigationAccessPayload.encodedPartBound(parts.get(send.next).size()),
            sender -> {
                if (!deliveries.canPublish(delivery) || delivery.accessSend != send
                        || delivery.projection != send.projection || delivery.desiredAccessRevision != send.revision) return false;

                sender.send(new NavigationAccessPayload(context.id().value(), delivery.sequence, data.hash(), send.revision,
                    send.projection.source.permitted(), Set.of(), send.next, parts.size(), parts.get(send.next)));
                if (++send.next < parts.size()) return true;
                delivery.sentAccessRevision = send.revision;
                delivery.accessSend = null;
                return false;
            });
    }

    private void releaseAccess(Delivery delivery) {
        var projection = delivery.projection;
        if (projection == null) return;

        ServerRuntime.get(server).assetSendScheduler().cancel(delivery.accessKey);
        delivery.accessSend = null;
        delivery.projection = null;
        if (--projection.recipients == 0) {
            projections.remove(projection.source);
            if (lastProjection == projection) lastProjection = null;
            if (projection.work != null) projection.work.cancel();
        }
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash) {
        request(player, id, sequence, hash, new NavigationTransferAddress(-1));
    }

    public void request(ServerPlayer player, UUID id, long sequence, String hash, NavigationTransferAddress address) {
        long page = address.value();
        if (data == null || !data.hash().equals(hash)) return;
        if (page == -1 && address.preloadPage() < 0) {
            if (!data.paged() && data.wholeAvailable()) deliveries.request(player, id, sequence, data.fragments());
            return;
        }
        if (!data.paged() || page < -1 && !data.hasPaths()) return;
        if (address.preloadPage() >= NavigationFragmentLayout.count(data.metadata().encodedBytes(), NavigationTransferData.PRELOAD_PAGE_BYTES)) return;
        if (page >= 0 && data.sharded() != (address.physical() != null)) return;
        if (page < -1 && data.sharded() != (address.road() != null)) return;
        var recipient = deliveries.requestRecipient(player, id, sequence);
        if (recipient == null) return;
        if (recipient.pages == null) recipient.pages = new NavigationPageDelivery(
            ServerRuntime.get(server).assetSendScheduler(), data, context, recipient,
            preload -> (preload ? preloadReads : pageReads).decrementAndGet());
        recipient.pages.request(address);
        if (deliveries.active().size() == 1) admitPageReads(List.of(recipient), address.preloadPage() >= 0);
    }
    public void forget(UUID player) { deliveries.forget(player); }
    public void forget(ServerPlayer player) { deliveries.forget(player); }
}
