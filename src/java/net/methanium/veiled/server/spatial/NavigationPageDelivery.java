package net.methanium.veiled.server.spatial;

import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.spatial.navigation.page.NavigationPageId;
import net.methanium.veiled.infrastructure.navigation.page.ShardedNavigationFile;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationBatchHistory;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.spatial.navigation.NavigationTransferAddress;
import net.methanium.veiled.infrastructure.navigation.storage.NavigationAssetException;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationGraphRequestPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationReadFailurePayload;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.SpatialContextView;

final class NavigationPageDelivery {
    enum Admission { EMPTY, ADMITTED, BUSY }
    static final int REQUESTS_PER_PEER = NavigationGraphRequestPayload.MAX_IN_FLIGHT;
    private static final int FRAGMENT_BYTES = NavigationTransferData.FRAGMENT_BYTES;

    private static final class Send {
        final NavigationTransferAddress key;
        final NavigationTransferAddress address;
        WorldIoExecutor.CancellableSubmission<NavigationTransferData.Fragment> buffer;
        NavigationAssetException.Kind failure;
        int next;

        Send(NavigationTransferAddress key, NavigationTransferAddress address) {
            this.key = key;
            this.address = address;
        }
    }

    private final LinkedHashMap<NavigationTransferAddress, Send> sends = new LinkedHashMap<>();
    private final NavigationBatchHistory delivery = new NavigationBatchHistory();
    private final AssetSendScheduler scheduler;
    private final NavigationTransferData data;
    private final SpatialContextView context;
    private final SpatialTransfers.Recipient recipient;
    private final Consumer<Boolean> releaseSlot;

    NavigationPageDelivery(AssetSendScheduler scheduler, NavigationTransferData data, SpatialContextView context,
            SpatialTransfers.Recipient recipient, Consumer<Boolean> releaseSlot) {
        this.scheduler = scheduler;
        this.data = data;
        this.context = context;
        this.recipient = recipient;
        this.releaseSlot = releaseSlot;
    }

    void request(NavigationTransferAddress address) {
        var key = address.withAttempt(0);
        var current = sends.get(key);
        if (current != null) {
            if (current.address.attempt() >= address.attempt()) return;
            remove(current);
        }
        boolean preload = address.preloadPage() >= 0;
        long pending = sends.keySet().stream().filter(queued -> (queued.preloadPage() >= 0) == preload).count();
        if (pending >= (preload ? 1 : REQUESTS_PER_PEER)) {
            // Requests the client has abandoned can still occupy the queue, so refuse visibly rather than strand this one.
            ServerPlayNetworking.send(recipient.player, new NavigationReadFailurePayload(context.id().value(), recipient.sequence,
                data.hash(), address, NavigationReadFailureKind.BUSY));
            return;
        }
        sends.put(key, new Send(key, address));
    }

    Admission admit(boolean preload) {
        for (var send : sends.values()) {
            if (send.buffer != null || send.failure != null || (send.address.preloadPage() >= 0) != preload) continue;
            try {
                if (prefetch(send)) return Admission.ADMITTED;
            } catch (RuntimeException failure) {
                markReadFailure(send, failure);
                continue;
            }
            sends.putLast(send.key, send);
            return Admission.BUSY;
        }
        return Admission.EMPTY;
    }

    void tick(BooleanSupplier current) {
        for (var send : List.copyOf(sends.values())) {
            if (send.failure == null && send.buffer != null && send.buffer.workerFinished().isDone()) {
                try {
                    var fragment = send.buffer.completion().join();
                    scheduler.offer(send, recipient.player, () -> FRAGMENT_BYTES + 512, sender -> emit(send, fragment, current, sender));
                } catch (RuntimeException failure) {
                    markReadFailure(send, failure);
                }
            }
            if (send.failure != null) scheduler.offer(send, recipient.player, () -> 512, sender -> emitFailure(send, current, sender));
        }
    }

    private static void markReadFailure(Send send, RuntimeException failure) {
        Veiled.LOGGER.debug("Navigation page read failed", failure);
        var kind = NavigationAssetException.kindOf(failure);
        send.failure = kind == null ? NavigationAssetException.Kind.TRANSIENT_TRANSFER : kind;
    }

    private boolean prefetch(Send send) {
        var address = send.address;
        var work = address.preloadPage() >= 0 ? data.prefetchPreloadPage(address.preloadPage())
            : address.physicalPages().size() == 1 ? data.prefetchPhysical(address.physical())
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
        if (!current.getAsBoolean() || sends.get(send.key) != send) {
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

    private boolean emitFailure(Send send, BooleanSupplier current, AssetSendScheduler.FragmentSender sender) {
        if (current.getAsBoolean() && sends.get(send.key) == send) {
            sender.send(new NavigationReadFailurePayload(context.id().value(), recipient.sequence,
                data.hash(), send.address, wireKind(send.failure)));
        }
        remove(send);
        return false;
    }

    private void remove(Send send) {
        if (!sends.remove(send.key, send)) return;
        scheduler.cancel(send);
        if (send.buffer != null) {
            send.buffer.cancel();
            send.buffer.completion().thenAccept(NavigationTransferData.Fragment::close);
            send.buffer.workerFinished().thenRun(() -> releaseSlot.accept(send.address.preloadPage() >= 0));
        }
    }

    void clear() {
        for (var send : List.copyOf(sends.values())) remove(send);
    }
    private static NavigationReadFailureKind wireKind(NavigationAssetException.Kind kind) {
        return switch (kind) {
            case TRANSIENT_TRANSFER -> NavigationReadFailureKind.TRANSIENT_TRANSFER;
            case INCOMPATIBLE_ARTIFACT -> NavigationReadFailureKind.INCOMPATIBLE_ARTIFACT;
            case INVALID_ARTIFACT -> NavigationReadFailureKind.INVALID_ARTIFACT;
            case READ_UNAVAILABLE -> NavigationReadFailureKind.READ_UNAVAILABLE;
        };
    }
}
