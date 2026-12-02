package net.methanium.veiled.server.recap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.network.recap.RecapFragmentPayload;
import net.methanium.veiled.network.recap.RecapManifestPayload;
import net.methanium.veiled.network.recap.RecapProtocol;
import net.methanium.veiled.network.recap.RecapUnavailablePayload;
import net.methanium.veiled.network.recap.RecapUnavailableReason;
import net.methanium.veiled.network.recap.RequestRecapPayload;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.methanium.veiled.server.runtime.AssetSendScheduler.FragmentSender;
import net.minecraft.server.level.ServerPlayer;

final class RecapLegacyTransfers {
    private static final int MAX_TRANSFERS = 32;
    private static final int FRAGMENT_BYTES = RecapProtocol.LIMITS.maxFragmentBytes();

    private record Key(UUID player, RecapKey recap) {}

    private static final class Transfer {
        final Key key;
        final RecapTransferContext.Recipient recipient;
        final UUID request;
        final String hash;
        final int fragmentCount;
        int index;
        boolean queued;
        CompletableFuture<byte[]> reading;

        Transfer(ServerPlayer player, MatchRecapArchive.Entry entry, UUID request,
                RecapArchiveManifest.FileReceipt legacy) {
            key = new Key(player.getUUID(), entry.key());
            recipient = new RecapTransferContext.Recipient(player, entry);
            this.request = request;
            hash = legacy.hash();
            fragmentCount = Math.toIntExact((legacy.bytes() + FRAGMENT_BYTES - 1) / FRAGMENT_BYTES);
        }
    }

    private final Map<Key, Transfer> active = new LinkedHashMap<>();
    private final RecapTransferContext context;
    RecapLegacyTransfers(RecapTransferContext context) {
        this.context = context;
    }

    boolean start(ServerPlayer player, MatchRecapArchive.Entry entry, RequestRecapPayload request) {
        var legacy = entry.legacy(player.getUUID());
        if (legacy == null) throw new IllegalArgumentException("No legacy recap encoding");
        var transfer = new Transfer(player, entry, request.requestId(), legacy);
        if (!context.connected(transfer.recipient) || !context.authorized(transfer.recipient)) return false;
        var previous = active.get(transfer.key);
        if (previous != null) cancel(previous);
        if (active.size() >= MAX_TRANSFERS) return false;

        active.put(transfer.key, transfer);
        context.packets().send(player, new RecapManifestPayload(entry.key(), entry.revision(), transfer.request,
            legacy.hash(), transfer.fragmentCount, Math.toIntExact(legacy.bytes())));
        return true;
    }

    void tick() {
        for (var transfer : new ArrayList<>(active.values())) {
            if (!context.connected(transfer.recipient)) {
                cancel(transfer);
                continue;
            }
            if (!context.authorized(transfer.recipient)) {
                fail(transfer, RecapUnavailableReason.EXPIRED);
                continue;
            }
            if (transfer.queued) continue;
            if (transfer.reading == null) {
                var submission = context.archive().readLegacy(transfer.recipient.entry(), transfer.key.player(), transfer.index);
                if (submission != null && submission.admitted()) transfer.reading = submission.completion();
                continue;
            }
            if (!transfer.reading.isDone()) continue;

            byte[] bytes;
            try {
                bytes = transfer.reading.join();
            } catch (CompletionException failure) {
                fail(transfer, RecapUnavailableReason.FAILED);
                continue;
            }
            transfer.queued = context.assets().offer(transfer, transfer.recipient.player(), () -> bytes.length + 256, sender -> deliver(transfer, bytes, sender));
        }
    }

    private boolean deliver(Transfer transfer, byte[] bytes, FragmentSender sender) {
        if (active.get(transfer.key) != transfer || !context.connected(transfer.recipient)
                || !context.authorized(transfer.recipient)) {
            active.remove(transfer.key, transfer);
            return false;
        }
        sender.send(new RecapFragmentPayload(transfer.recipient.entry().key(), transfer.recipient.entry().revision(),
            transfer.request, transfer.hash, transfer.index++, bytes));
        transfer.queued = false;
        transfer.reading = null;
        active.remove(transfer.key, transfer);
        if (transfer.index < transfer.fragmentCount) active.put(transfer.key, transfer);
        return false;
    }

    private void fail(Transfer transfer, RecapUnavailableReason reason) {
        cancel(transfer);
        context.packets().send(transfer.recipient.player(), new RecapUnavailablePayload(transfer.recipient.entry().key(), transfer.recipient.entry().revision(), transfer.request, reason));
    }

    private void cancel(Transfer transfer) {
        active.remove(transfer.key, transfer);
        context.assets().cancel(transfer);
    }

    void disconnected(UUID player) {
        active.values().stream().filter(transfer -> transfer.key.player().equals(player)).toList().forEach(this::cancel);
    }

    void close() {
        new ArrayList<>(active.values()).forEach(this::cancel);
    }
}
