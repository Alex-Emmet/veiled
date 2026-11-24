package net.methanium.veiled.server.recap;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CompletionException;
import net.methanium.veiled.network.recap.RecapArchiveManifestPayload;
import net.methanium.veiled.network.recap.RecapArchivePagePayload;
import net.methanium.veiled.network.recap.RecapArchiveSection;
import net.methanium.veiled.network.recap.RecapArchiveWire;
import net.methanium.veiled.network.recap.RecapUnavailablePayload;
import net.methanium.veiled.network.recap.RecapUnavailableReason;
import net.methanium.veiled.network.recap.RequestRecapPagePayload;
import net.methanium.veiled.network.recap.RequestRecapPayload;
import net.minecraft.server.level.ServerPlayer;

final class RecapPageTransfers {
    private static final int MAX_PENDING_READS = 32;
    private static final int SESSION_IDLE_TICKS = 20 * 60;

    private static final class Viewer {
        final RecapTransferContext.Recipient recipient;
        final RecapArchiveWire.Attempt attempt;
        long lastUse;
        Pending pending;

        Viewer(ServerPlayer player, MatchRecapArchive.Entry entry, UUID request, long tick) {
            recipient = new RecapTransferContext.Recipient(player, entry);
            attempt = new RecapArchiveWire.Attempt(entry.key(), entry.revision(), request, UUID.randomUUID());
            lastUse = tick;
        }
    }

    private static final class Pending {
        final RecapArchiveSection section;
        final String cursor;
        final long ordinal, pageCount;
        CompletableFuture<RecapArchiveSectionFile.Page> reading;
        boolean queued;

        Pending(RecapArchiveSection section, String cursor, long ordinal, long pageCount) {
            this.section = section;
            this.cursor = cursor;
            this.ordinal = ordinal;
            this.pageCount = pageCount;
        }
    }

    private final Map<UUID, Viewer> viewers = new LinkedHashMap<>();
    private final RecapPageCursor cursors = new RecapPageCursor();
    private final RecapTransferContext context;
    private int pendingReads;

    RecapPageTransfers(RecapTransferContext context) {
        this.context = context;
    }

    void start(ServerPlayer player, MatchRecapArchive.Entry entry, RequestRecapPayload request) {
        UUID id = player.getUUID();
        var previous = viewers.get(id);
        if (previous != null) remove(previous);
        var viewer = new Viewer(player, entry, request.requestId(), context.server().getTickCount());
        var manifest = entry.manifest();
        var sections = new ArrayList<RecapArchiveManifestPayload.Section>();
        for (var section : RecapArchiveSection.values()) {
            var descriptor = manifest.sections().get(Integer.toString(section.tag()));
            sections.add(new RecapArchiveManifestPayload.Section(section, descriptor.rows(), descriptor.pages(),
                descriptor.bytes(), descriptor.indexHash()));
        }

        viewers.put(id, viewer);
        context.packets().send(player, new RecapArchiveManifestPayload(viewer.attempt, manifest.generation(), manifest.terminalFact(), manifest.outcomeFact(), entry.winner(),
            entry.aborted(), entry.result(id), sections));
    }

    void request(ServerPlayer player, RequestRecapPagePayload request) {
        var viewer = viewers.get(player.getUUID());
        var address = request.address();
        if (viewer == null || viewer.recipient.player() != player || !context.connected(viewer.recipient) || !viewer.attempt.equals(address.attempt())) return;
        if (!context.authorized(viewer.recipient)) {
            unavailable(viewer, RecapUnavailableReason.EXPIRED);
            return;
        }

        long ordinal = cursors.decode(viewer.attempt.token(), player.getUUID(), address.section(), address.cursor());
        var section = viewer.recipient.entry().manifest().sections().get(Integer.toString(address.section().tag()));
        if (ordinal < 0 || ordinal >= section.pages()) return;
        if (viewer.pending != null) return;
        if (pendingReads >= MAX_PENDING_READS) {
            unavailable(viewer, RecapUnavailableReason.BUSY);
            return;
        }

        viewer.lastUse = context.server().getTickCount();
        viewer.pending = new Pending(address.section(), address.cursor(), ordinal, section.pages());
        pendingReads++;
    }

    void tick() {
        long tick = context.server().getTickCount();
        for (var viewer : new ArrayList<>(viewers.values())) {
            if (!context.connected(viewer.recipient) || viewer.pending == null && tick - viewer.lastUse >= SESSION_IDLE_TICKS) {
                remove(viewer);
                continue;
            }
            if (!context.authorized(viewer.recipient)) {
                unavailable(viewer, RecapUnavailableReason.EXPIRED);
                continue;
            }
            var pending = viewer.pending;
            if (pending == null || pending.queued) continue;
            if (pending.reading == null) {
                var submission = context.archive().readPage(viewer.recipient.entry(), viewer.recipient.player().getUUID(), pending.section, pending.ordinal);
                if (submission != null && submission.admitted()) pending.reading = submission.completion();
                continue;
            }
            if (!pending.reading.isDone()) continue;
            RecapArchiveSectionFile.Page buffered;
            try {
                buffered = pending.reading.join();
            } catch (CompletionException failed) {
                unavailable(viewer, RecapUnavailableReason.FAILED);
                continue;
            }
            pending.queued = context.assets().offer(pending, viewer.recipient.player(), () -> buffered.bytes().length + 384,
                () -> deliver(viewer, pending, buffered));
        }
    }

    private boolean deliver(Viewer viewer, Pending pending, RecapArchiveSectionFile.Page page) {
        if (viewer.pending != pending || !context.connected(viewer.recipient)
                || !context.authorized(viewer.recipient)) {
            remove(viewer);
            return false;
        }
        long next = pending.ordinal + 1;
        String cursor = next < pending.pageCount ? cursors.encode(viewer.attempt.token(), viewer.recipient.player().getUUID(), pending.section, next) : "";
        context.packets().send(viewer.recipient.player(), new RecapArchivePagePayload(
            new RecapArchiveWire.Address(viewer.attempt, pending.section, pending.cursor), pending.ordinal, page.row(), page.part(),
            page.lastPart(), cursor, page.hash(), page.bytes()));
        viewer.pending = null;
        pendingReads--;
        viewer.lastUse = context.server().getTickCount();
        return false;
    }

    private void unavailable(Viewer viewer, RecapUnavailableReason reason) {
        remove(viewer);
        context.packets().send(viewer.recipient.player(), new RecapUnavailablePayload(viewer.recipient.entry().key(), viewer.recipient.entry().revision(), viewer.attempt.request(), reason));
    }

    private void remove(Viewer viewer) {
        if (!viewers.remove(viewer.recipient.player().getUUID(), viewer)) return;
        if (viewer.pending != null) {
            context.assets().cancel(viewer.pending);
            viewer.pending = null;
            pendingReads--;
        }
    }

    void disconnected(UUID player) {
        var viewer = viewers.get(player);
        if (viewer != null) remove(viewer);
    }

    void close() {
        new ArrayList<>(viewers.values()).forEach(this::remove);
    }
}
