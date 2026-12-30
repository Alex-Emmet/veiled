package net.methanium.veiled.server.spatial;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.function.BooleanSupplier;
import net.fabricmc.fabric.api.networking.v1.ServerPlayNetworking;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.infrastructure.navigation.runtime.NavigationTransferData;
import net.methanium.veiled.infrastructure.world.worker.WorldIoExecutor;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceAddress;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFailurePayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceFragmentPayload;
import net.methanium.veiled.network.payload.gameplay.spatial.NavigationPieceRequestPayload;
import net.methanium.veiled.network.view.spatial.NavigationReadFailureKind;
import net.methanium.veiled.server.runtime.AssetSendScheduler;
import net.methanium.veiled.spatial.navigation.NavigationFragmentLayout;

/** The pieces one player asked for, in the order they asked. */
final class NavigationPieceDelivery {
    enum Admission { EMPTY, ADMITTED, BUSY }

    private static final int FRAGMENT_BYTES = NavigationPieceFragmentPayload.FRAGMENT_BYTES;

    private static final class Send {
        final NavigationPieceAddress address;
        WorldIoExecutor.CancellableSubmission<byte[]> read;
        byte[] bytes;
        NavigationReadFailureKind failure;
        int next;

        Send(NavigationPieceAddress address) { this.address = address; }
    }

    private final LinkedHashMap<Integer, Send> sends = new LinkedHashMap<>();
    private final AssetSendScheduler scheduler;
    private final NavigationTransferData data;
    private final byte[] tableBytes;
    private final SpatialTransfers.Recipient recipient;
    private final Runnable releaseSlot;

    NavigationPieceDelivery(AssetSendScheduler scheduler, NavigationTransferData data, byte[] tableBytes,
            SpatialTransfers.Recipient recipient, Runnable releaseSlot) {
        this.scheduler = scheduler;
        this.data = data;
        this.tableBytes = tableBytes;
        this.recipient = recipient;
        this.releaseSlot = releaseSlot;
    }

    void request(NavigationPieceAddress address) {
        var current = sends.get(address.piece());
        if (current != null) {
            if (current.address.attempt() >= address.attempt()) return;
            remove(current);
        }
        if (sends.size() >= NavigationPieceRequestPayload.MAX_IN_FLIGHT) {
            // Requests the client has abandoned can still occupy the queue, so refuse visibly rather than strand this one.
            ServerPlayNetworking.send(recipient.player, new NavigationPieceFailurePayload(address, NavigationReadFailureKind.BUSY));
            return;
        }
        var send = new Send(address);
        if (address.piece() == NavigationPieceAddress.TABLE) send.bytes = tableBytes;
        sends.put(address.piece(), send);
    }

    /** Starts the next read. The caller counts it until {@code releaseSlot} runs. */
    Admission admit() {
        for (var send : sends.values()) {
            if (send.bytes != null || send.read != null || send.failure != null) continue;
            try {
                var read = data.read(send.address.piece());
                if (!read.admitted()) return Admission.BUSY;
                send.read = read;
                read.workerFinished().thenRun(releaseSlot);
                return Admission.ADMITTED;
            } catch (RuntimeException failure) {
                fail(send, failure);
            }
        }
        return Admission.EMPTY;
    }

    void tick(BooleanSupplier current) {
        for (var send : List.copyOf(sends.values())) {
            if (send.bytes == null && send.failure == null && send.read != null && send.read.workerFinished().isDone()) {
                try {
                    send.bytes = send.read.completion().join();
                } catch (RuntimeException failure) {
                    fail(send, failure);
                }
            }
            if (send.failure != null) scheduler.offer(send, recipient.player, () -> 512, sender -> emitFailure(send, current, sender));
            else if (send.bytes != null) scheduler.offer(send, recipient.player, () -> FRAGMENT_BYTES + 512, sender -> emit(send, current, sender));
        }
    }

    private static void fail(Send send, RuntimeException failure) {
        Veiled.LOGGER.debug("Navigation piece read failed", failure);
        send.failure = NavigationReadFailureKind.FAILED;
    }

    private boolean emit(Send send, BooleanSupplier current, AssetSendScheduler.FragmentSender sender) {
        if (!current.getAsBoolean() || sends.get(send.address.piece()) != send) {
            remove(send);
            return false;
        }

        int offset = send.next * FRAGMENT_BYTES;
        sender.send(new NavigationPieceFragmentPayload(send.address, send.bytes.length, send.next,
            Arrays.copyOfRange(send.bytes, offset, Math.min(send.bytes.length, offset + FRAGMENT_BYTES))));
        if (++send.next < NavigationFragmentLayout.count(send.bytes.length, FRAGMENT_BYTES)) return true;
        remove(send);
        return false;
    }

    private boolean emitFailure(Send send, BooleanSupplier current, AssetSendScheduler.FragmentSender sender) {
        if (current.getAsBoolean() && sends.get(send.address.piece()) == send)
            sender.send(new NavigationPieceFailurePayload(send.address, send.failure));
        remove(send);
        return false;
    }

    private void remove(Send send) {
        if (!sends.remove(send.address.piece(), send)) return;
        scheduler.cancel(send);
        if (send.read != null) send.read.cancel();
    }

    void clear() {
        for (var send : List.copyOf(sends.values())) remove(send);
    }
}
