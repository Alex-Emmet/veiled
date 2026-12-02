package net.methanium.veiled.server.spatial;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.IntSupplier;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationBatchHistory;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.SpatialContextView;

final class NavigationPageDelivery {
    static final int REQUESTS_PER_PEER = 8;
    private static final int FRAGMENT_BYTES = NavigationTransferData.FRAGMENT_BYTES;

    private static final class Send {
        final NavigationTransferAddress address;
        WorldIoExecutor.CancellableSubmission<NavigationTransferData.Fragment> buffer;
        int next;

        Send(NavigationTransferAddress address) { this.address = address; }
    }

    private final LinkedHashMap<NavigationTransferAddress, Send> sends = new LinkedHashMap<>();
    private final NavigationBatchHistory delivery = new NavigationBatchHistory();
    private final AssetSendScheduler scheduler;
    private final NavigationTransferData data;
    private final SpatialContextView context;
    private final SpatialTransfers.Recipient recipient;

    NavigationPageDelivery(AssetSendScheduler scheduler, NavigationTransferData data, SpatialContextView context,
            SpatialTransfers.Recipient recipient) {
        this.scheduler = scheduler;
        this.data = data;
        this.context = context;
        this.recipient = recipient;
    }

    void request(NavigationTransferAddress address, IntSupplier availableSlots) {
        boolean preload = address.preloadPage() >= 0;
        long pending = sends.keySet().stream().filter(key -> (key.preloadPage() >= 0) == preload).count();
        if (!sends.containsKey(address) && pending >= (preload ? 1 : REQUESTS_PER_PEER)) return;
        var send = sends.computeIfAbsent(address, Send::new);
        if (send.buffer == null && availableSlots.getAsInt() > 0) prefetch(send);
    }

    int active(boolean preload) {
        return (int) sends.values().stream().filter(send -> send.buffer != null && (send.address.preloadPage() >= 0) == preload).count();
    }

    int tick(int availableSlots, boolean preload, BooleanSupplier current) {
        int started = 0;
        for (var send : List.copyOf(sends.values())) {
            if ((send.address.preloadPage() >= 0) != preload) continue;
            if (send.buffer == null && started < availableSlots) {
                if (prefetch(send)) started++;
                else availableSlots = started;
            }
            if (send.buffer == null || !send.buffer.workerFinished().isDone()) continue;
            try {
                var fragment = send.buffer.completion().join();
                scheduler.offer(send, recipient.player, () -> FRAGMENT_BYTES + 512, sender -> emit(send, fragment, current, sender));
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Navigation page read failed", failure);
                remove(send);
            }
        }
        return started;
    }

    private boolean prefetch(Send send) {
        var address = send.address;
        var work = address.preloadPage() >= 0 ? data.prefetchPreloadPage(address.preloadPage())
            : !address.physicalPages().isEmpty() ? data.prefetch(address.physicalPages(), FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK,
                delivery.snapshot(ShardedNavigationFile.localityAnchor(address.physicalPages())))
            : address.physical() != null ? data.prefetch(address.physical(), FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK,
                delivery.snapshot(address.physical()))
            : address.value() >= 0 ? data.prefetch(new NavigationPageId(address.value()))
            : data.prefetch(address.authored());
        if (!work.admitted()) return false;
        send.buffer = work;
        return true;
    }

    private boolean emit(Send send, NavigationTransferData.Fragment data, BooleanSupplier current,
            AssetSendScheduler.FragmentSender sender) {
        if (!current.getAsBoolean() || sends.get(send.address) != send) {
            remove(send);
            return false;
        }

        sender.send(new NavigationGraphFragmentPayload(context.id().value(), recipient.sequence,
            this.data.hash(), send.address, data.length(), send.next, data.fragment(send.next)));
        send.next++;
        if (send.next < NavigationFragmentLayout.count(data.length(), FRAGMENT_BYTES)) return true;
        delivery.sent(data.included());
        remove(send);
        return false;
    }

    private void remove(Send send) {
        if (!sends.remove(send.address, send)) return;
        scheduler.cancel(send);
        if (send.buffer != null) {
            send.buffer.cancel();
            send.buffer.completion().thenAccept(NavigationTransferData.Fragment::close);
        }
    }

    void clear() {
        for (var send : List.copyOf(sends.values())) remove(send);
    }
}
