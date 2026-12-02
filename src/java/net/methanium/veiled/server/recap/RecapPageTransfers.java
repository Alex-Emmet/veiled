package net.methanium.veiled.server.recap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.network.recap.RecapArchiveManifestPayload;
import net.methanium.veiled.network.recap.RecapArchivePagePayload;
import net.methanium.veiled.network.recap.RecapArchivePagePayload.Status;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapArchiveWire;
import net.methanium.veiled.network.recap.RecapUnavailablePayload;
import net.methanium.veiled.network.recap.RecapUnavailableReason;
import net.methanium.veiled.network.recap.RequestRecapPagePayload;
import net.methanium.veiled.network.recap.RequestRecapPayload;
import net.methanium.veiled.presentation.recap.model.RecapKey;
import net.methanium.veiled.server.runtime.AssetSendScheduler.FragmentSender;
import net.minecraft.server.level.ServerPlayer;

final class RecapPageTransfers {
    private static final int MAX_PENDING_READS = 32;
    private static final int MAX_VIEWER_ARCHIVES = 4;

    private record ViewerKey(UUID player, RecapKey archive) {}

    private static final class Viewer {
        final ViewerKey key;
        final RecapTransferContext.Recipient recipient;
        final RecapArchiveWire.Attempt attempt;
        Pending pending;

        Viewer(ServerPlayer player, MatchRecapArchive.Entry entry, UUID request) {
            key = new ViewerKey(player.getUUID(), entry.key());
            recipient = new RecapTransferContext.Recipient(player, entry);
            attempt = new RecapArchiveWire.Attempt(entry.key(), entry.revision(), request, UUID.randomUUID());
        }
    }

    private static final class Pending {
        final RecapArchiveWire.Address address;
        final long ordinal;
        CompletableFuture<RecapArchivePageStore.Page> reading;
        boolean queued;

        Pending(RecapArchiveWire.Address address, long ordinal) {
            this.address = address;
            this.ordinal = ordinal;
        }
    }

    private final Map<ViewerKey, Viewer> viewers = new LinkedHashMap<>(16, 0.75f, true);
    private final RecapPageCursor cursors = new RecapPageCursor();
    private final RecapTransferContext context;
    private int pendingReads;

    RecapPageTransfers(RecapTransferContext context) {
        this.context = context;
    }

    void start(ServerPlayer player, MatchRecapArchive.Entry entry, RequestRecapPayload request) {
        var viewer = new Viewer(player, entry, request.requestId());
        if (!context.connected(viewer.recipient) || !context.authorized(viewer.recipient)) return;

        var previous = viewers.get(viewer.key);
        if (previous != null) remove(previous);
        var active = viewers.values().stream().filter(other -> other.key.player().equals(viewer.key.player())).toList();
        if (active.size() >= MAX_VIEWER_ARCHIVES) remove(active.getFirst());

        var manifest = entry.manifest(player.getUUID());
        var sections = new ArrayList<RecapArchiveManifestPayload.Section>();
        for (var section : RecapArchiveSection.values()) {
            var descriptor = manifest.sections().get(Integer.toString(section.tag()));
            sections.add(new RecapArchiveManifestPayload.Section(section, descriptor.rows(), descriptor.pages(), descriptor.bytes()));
        }

        viewers.put(viewer.key, viewer);
        context.packets().send(player, new RecapArchiveManifestPayload(viewer.attempt, manifest.generation(), manifest.terminalFact(),
            manifest.evaluatedAfterFact(), entry.winner(), entry.aborted(), entry.result(player.getUUID()), sections));
    }

    void request(ServerPlayer player, RequestRecapPagePayload request) {
        var address = request.address();
        var viewer = viewers.get(new ViewerKey(player.getUUID(), address.attempt().key()));
        if (viewer == null || viewer.recipient.player() != player || !context.connected(viewer.recipient)
                || !viewer.attempt.equals(address.attempt())) {
            var entry = context.archive().find(address.attempt().key(), player.getUUID());
            if (entry == null) {
                context.packets().send(player, new RecapUnavailablePayload(address.attempt().key(),
                    address.attempt().revision(), address.attempt().request(), RecapUnavailableReason.EXPIRED));
            } else reply(player, address, Status.RESTART);
            return;
        }
        if (!context.authorized(viewer.recipient)) {
            expired(viewer);
            return;
        }

        long ordinal = -1;
        if (!address.cursor().isEmpty()) {
            long boundary = cursors.decode(viewer.attempt.token(), player.getUUID(), address.section(), address.identity(), address.cursor());
            if (boundary == 0) {
                reply(player, address, Status.RESTART);
                return;
            }
            ordinal = Math.abs(boundary) - 1;
        }
        if (viewer.pending != null || pendingReads >= MAX_PENDING_READS) {
            reply(player, address, Status.BUSY);
            return;
        }

        viewer.pending = new Pending(address, ordinal);
        pendingReads++;
    }

    void tick() {
        for (var viewer : new ArrayList<>(viewers.values())) {
            if (!context.connected(viewer.recipient)) {
                remove(viewer);
                continue;
            }
            if (!context.authorized(viewer.recipient)) {
                expired(viewer);
                continue;
            }

            var pending = viewer.pending;
            if (pending == null || pending.queued) continue;
            if (pending.reading == null) {
                var submission = context.archive().readPage(viewer.recipient.entry(), viewer.key.player(),
                    pending.address.section(), pending.address.identity(), pending.ordinal);
                if (submission != null && submission.admitted()) pending.reading = submission.completion();
                continue;
            }
            if (!pending.reading.isDone()) continue;

            RecapArchivePageStore.Page page;
            try {
                page = pending.reading.join();
            } catch (CompletionException failed) {
                Veiled.LOGGER.warn("Could not read recap section {}", pending.address.section(), failed.getCause());
                reply(viewer.recipient.player(), pending.address, Status.FAILED);
                settle(viewer);
                continue;
            }
            int bytes = page == null ? 0 : page.chunk().bytes().length;
            pending.queued = context.assets().offer(pending, viewer.recipient.player(), () -> bytes + 1024,
                sender -> deliver(viewer, pending, page, sender));
        }
    }

    private boolean deliver(Viewer viewer, Pending pending, RecapArchivePageStore.Page page, FragmentSender sender) {
        if (viewer.pending != pending || !context.connected(viewer.recipient)) {
            remove(viewer);
            return false;
        }
        if (!context.authorized(viewer.recipient)) {
            expired(viewer);
            return false;
        }

        var player = viewer.recipient.player();
        if (page == null) {
            reply(player, pending.address, Status.ABSENT);
        } else {
            var address = pending.address;
            var trail = address.section() == RecapArchiveSection.TIMELINE && !address.identity().isEmpty()
                ? new RecapArchiveWire.Address(address.attempt(), address.section(), "", "") : address;
            long next = page.ordinal() + 1;
            String before = page.previous() == null ? "" : cursor(trail, viewer.key.player(), -page.previous() - 1);
            String after = next >= page.end() ? "" : cursor(trail, viewer.key.player(), next + 1);
            var chunk = page.chunk();
            sender.send(new RecapArchivePagePayload(address, Status.PRESENT, page.ordinal(), chunk.row(),
                chunk.part(), chunk.lastPart(), before, after, chunk.hash(), chunk.bytes()));
        }
        settle(viewer);
        return false;
    }

    private String cursor(RecapArchiveWire.Address address, UUID player, long boundary) {
        return cursors.encode(address.attempt().token(), player, address.section(), address.identity(), boundary);
    }

    private void reply(ServerPlayer player, RecapArchiveWire.Address address, Status status) {
        context.packets().send(player, new RecapArchivePagePayload(address, status));
    }

    private void expired(Viewer viewer) {
        remove(viewer);
        context.packets().send(viewer.recipient.player(), new RecapUnavailablePayload(viewer.recipient.entry().key(),
            viewer.recipient.entry().revision(), viewer.attempt.request(), RecapUnavailableReason.EXPIRED));
    }

    private void settle(Viewer viewer) {
        viewer.pending = null;
        pendingReads--;
    }

    private void remove(Viewer viewer) {
        if (!viewers.remove(viewer.key, viewer) || viewer.pending == null) return;
        context.assets().cancel(viewer.pending);
        settle(viewer);
    }

    void disconnected(UUID player) {
        new ArrayList<>(viewers.values()).stream().filter(viewer -> viewer.key.player().equals(player)).forEach(this::remove);
    }

    void close() {
        new ArrayList<>(viewers.values()).forEach(this::remove);
    }
}
