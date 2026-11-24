package net.methanium.veiled.server.spatial;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.page.NavigationPageId;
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

    void request(NavigationTransferAddress address) {
        if (sends.size() < REQUESTS_PER_PEER) sends.computeIfAbsent(address, Send::new);
    }

    int active() { return (int) sends.values().stream().filter(send -> send.buffer != null).count(); }

    int tick(int availableSlots, BooleanSupplier current) {
        int started = 0;
        for (var send : List.copyOf(sends.values())) {
            if (send.buffer == null && started < availableSlots) {
                var address = send.address;
                var work = address.physical() != null ? data.prefetch(address.physical(), FRAGMENT_BYTES * AssetSendScheduler.MAX_PEER_PER_TICK)
                    : address.value() >= 0 ? data.prefetch(new NavigationPageId(address.value()))
                    : data.prefetch(address.authored());
                if (!work.admitted()) break;
                send.buffer = work;
                started++;
            }
            if (send.buffer == null || !send.buffer.workerFinished().isDone()) continue;
            try {
                var fragment = send.buffer.completion().join();
                scheduler.offer(send, recipient.player, () -> FRAGMENT_BYTES + 512, () -> emit(send, fragment, current));
            } catch (RuntimeException failure) {
                Veiled.LOGGER.debug("Navigation page read failed", failure);
                remove(send);
            }
        }
        return started;
    }

    private boolean emit(Send send, NavigationTransferData.Fragment data, BooleanSupplier current) {
        if (!current.getAsBoolean() || sends.get(send.address) != send) {
            remove(send);
            return false;
        }

        ServerPlayNetworking.send(recipient.player, new NavigationGraphFragmentPayload(context.id().value(), recipient.sequence,
            this.data.hash(), send.address, data.length(), send.next, data.fragment(send.next)));
        send.next++;
        if (send.next < NavigationFragmentLayout.count(data.length(), FRAGMENT_BYTES)) return true;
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
