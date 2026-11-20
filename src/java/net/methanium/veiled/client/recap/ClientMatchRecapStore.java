package net.methanium.veiled.client.recap;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.setup.room.PrivateRoomScreen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.screen.recap.MatchRecapScreen;
import net.methanium.veiled.client.screen.recap.RecapOwnedSurface;

import java.util.*;
import java.util.concurrent.*;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientMatchLifecycleState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.client.diagnostics.ClientDiagnostics;
import net.methanium.veiled.client.diagnostics.WorkOutcome;
import net.methanium.veiled.debug.client.DiagnosticFailurePoint;
import net.methanium.veiled.debug.client.DiagnosticStage;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.recap.*;
import net.methanium.veiled.presentation.recap.model.*;
import net.minecraft.client.Minecraft;

/** Connection-scoped state. Only pure document decoding leaves the client thread. */
public final class ClientMatchRecapStore {
    public static final class Entry {
        public RecapAvailablePayload header;
        public MatchRecap recap;
        public RecapTransfer transfer;
        public RecapPresentationLease automaticPresentation;
        public RecapLoadState loadState = RecapLoadState.PREPARING;
        public RecapUnavailableReason failureReason;
        public RecapVisitGate.Page page = RecapVisitGate.Page.SUMMARY;
        public int summaryScroll, historyScroll;
        public Long historyAnchor;
        public int historyAnchorOffset;
        public boolean returnToLetters, automaticVisit;
        private UUID requestId;
        private int attempts;
        private long started = System.nanoTime(), retryAt, decodeToken;
        private ClientDiagnostics.WorkToken decodeWork;
        private RecapDiagnostics.Reason deferredReason;
        private Entry(RecapAvailablePayload header) { this.header = header; }
        public boolean failed() { return loadState.failed(); }
        public RecapVisitGate gate() { return automaticPresentation == null ? null : automaticPresentation.gate(); }
        public UUID requestId() { return requestId; }
    }
    private record ReturnTicket(long connectionGeneration, UUID matchId, long lifecycleRevision) {}
    private static final Map<RecapKey, Entry> entries = new HashMap<>();
    private static final Map<UUID, ReturnTicket> returns = new HashMap<>();
    private static UUID observedMatch;
    private static UUID activeMatch;
    private static volatile long generation;
    private static long resourceGeneration;
    private static RecapPresentationSettings settings;
    private record LiveReceipt(RecapKey key, long revision, String contentHash, UUID admission, MatchRecap recap) {}
    private static LiveReceipt liveReceipt;
    private static final CompletableFuture<Void> decoderStopped = new CompletableFuture<>();
    private static boolean stopping;
    private static final ThreadPoolExecutor decoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), runnable -> {
            var thread = new Thread(runnable, "Veiled-Recap-Decoder"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy()) {
            @Override protected void terminated() { decoderStopped.complete(null); }
        };
    private ClientMatchRecapStore() {}

    public static CompletableFuture<Void> quiesce() {
        if (stopping) return decoderStopped;
        stopping = true;
        try { clear(); }
        finally { decoder.shutdownNow(); }
        return decoderStopped;
    }

    private static void cancelDecode(Entry entry) {
        var work = entry.decodeWork;
        entry.decodeWork = null;
        if (work != null) ClientDiagnostics.completeWork(DiagnosticStage.RECAP_DECODE, work, 0, WorkOutcome.CANCELLED, null, null);
    }

    public static void clear() {
        entries.values().forEach(ClientMatchRecapStore::invalidate);
        entries.clear(); returns.clear(); observedMatch = null; activeMatch = null; liveReceipt = null; generation++; decoder.getQueue().clear();
    }
    private static void invalidate(Entry e) {
        cancelDecode(e);
        e.decodeToken++; e.transfer = null; e.requestId = null;
        if (e.automaticPresentation != null) e.automaticPresentation.cancel();
    }
    public static long generation() { return generation; }
    public static long resourceGeneration() { return resourceGeneration; }
    public static void resourcesChanged() { resourceGeneration++; }
    public static void awaiting(UUID match) {
        var live = currentMatch();
        if (match != null && (live == null || live.equals(match))) observedMatch = match;
    }
    public static void lifecycleAccepted(MatchLifecyclePayload payload) {
        if (payload.matchId().equals(new UUID(0, 0))) return;
        if (payload.lifecycle() == MatchClientLifecycle.ACTIVE) {
            observedMatch = payload.matchId(); activeMatch = payload.matchId();
            if (liveReceipt != null && !liveReceipt.key().matchId().equals(payload.matchId())) liveReceipt = null;
            returns.keySet().removeIf(id -> !id.equals(observedMatch));
            for (var e : entries.values()) if (!e.header.key().matchId().equals(observedMatch)
                    && e.automaticPresentation != null) e.automaticPresentation.cancel();
        } else if (payload.lifecycle() == MatchClientLifecycle.GAME_END) { observedMatch = payload.matchId(); activeMatch = null; }
        else if (payload.lifecycle() == MatchClientLifecycle.WAITING) {
            if (payload.matchId().equals(activeMatch)) activeMatch = null;
            returns.put(payload.matchId(), new ReturnTicket(generation, payload.matchId(), payload.revision()));
            while (returns.size() > 4) returns.remove(returns.values().stream()
                .min(Comparator.comparingLong(ReturnTicket::lifecycleRevision)).orElseThrow().matchId());
        }
    }
    private static UUID currentMatch() {
        var live = ClientGameState.view();
        if (live != null) return live.matchId();
        var observer = net.methanium.veiled.client.session.ClientAudienceState.view();
        return observer == null ? null : observer.match().matchId();
    }
    public static void settings(RecapPresentationSettings value) { settings = Objects.requireNonNull(value); }
    public static RecapPresentationSettings settings() { if (settings == null) settings = RecapPresentationSettings.load(); return settings; }
    public static Entry get(RecapKey key) { return entries.get(key); }
    public static void observerAdmissionChanged(UUID previous, UUID next) {
        if (liveReceipt != null && previous != null && !Objects.equals(previous, next)
                && previous.equals(liveReceipt.admission())) liveReceipt = null;
    }
    public static void creditLiveSummary(RecapKey key, String contentHash, UUID admission, MatchRecap recap) {
        liveReceipt = new LiveReceipt(key, recap.revision(), contentHash, admission, recap);
        applyLiveReceipt(entries.get(key));
    }
    private static void applyLiveReceipt(Entry e) {
        if (e == null || liveReceipt == null || e.gate() == null || e.recap == null
                || !e.header.key().equals(liveReceipt.key()) || e.header.revision() != liveReceipt.revision()) return;
        net.methanium.veiled.presentation.recap.ending.MatchEndPlan expected;
        try { expected = net.methanium.veiled.presentation.recap.ending.MatchEndPlan.prepare(e.recap); }
        catch (IllegalArgumentException invalid) { liveReceipt = null; return; }
        if (!expected.complete() || !expected.contentHash().equals(liveReceipt.contentHash())
                || !expected.recap().equals(liveReceipt.recap())) return;
        e.gate().creditSummary();
        liveReceipt = null;
    }
    public static Entry latest() { return entries.values().stream().max(Comparator.comparingLong(e -> e.header.completionSequence())).orElse(null); }

    public static void available(RecapAvailablePayload payload) {
        var e = entries.get(payload.key());
        if (e != null && e.header.revision() > payload.revision()) return;
        if (e == null) { e = new Entry(payload); entries.put(payload.key(), e); }
        else if (e.header.revision() < payload.revision()) {
            cancelDecode(e);
            e.decodeToken++; e.transfer = null; e.requestId = null; e.recap = null;
            e.attempts = 0; e.loadState = RecapLoadState.PREPARING;
            e.failureReason = null; e.retryAt = 0;
            e.started = System.nanoTime();
            if (e.automaticPresentation != null) e.automaticPresentation.contentPending();
        }
        e.header = payload;
        if (payload.purpose() == RecapDeliveryPurpose.LIVE_MATCH_END && payload.key().matchId().equals(observedMatch)
                && e.automaticPresentation == null) {
            e.automaticPresentation = new RecapPresentationLease(new RecapVisitGate(
                settings().summaryMinimumDisplay(), settings().historyMinimumDisplay(), true));
        }
        applyLiveReceipt(e);
        if (payload.schemaVersion() != RecapProtocol.SCHEMA_VERSION) fail(e, RecapUnavailableReason.UNSUPPORTED, false);
        else if (e.recap == null && e.requestId == null && (!e.failed() || e.loadState == RecapLoadState.FAILED_RETRYABLE && payload.historyReady())
                && e.retryAt <= System.nanoTime()) request(e);
        while (entries.size() > 4) {
            var candidate = automaticCandidate();
            var oldest = entries.values().stream().filter(value -> value != candidate
                    && !RoomNavigation.belongsToRecap(Minecraft.getInstance().gui.screen(), value.header.key()))
                .min(Comparator.comparingLong(value -> value.header.completionSequence())).orElse(null);
            if (oldest == null) break;
            entries.remove(oldest.header.key()); invalidate(oldest);
        }
        if (Minecraft.getInstance().gui.screen() instanceof LiveVeiledScreen screen) screen.refreshFromView();
    }
    private static boolean matches(Entry e, long revision, UUID requestId) {
        return e != null && e.header.revision() == revision && requestId.equals(e.requestId);
    }
    public static void manifest(RecapManifestPayload payload) {
        var e = get(payload.key());
        if (!matches(e, payload.revision(), payload.requestId()) || e.loadState != RecapLoadState.REQUESTING) return;
        if (entries.values().stream().filter(other -> other.transfer != null).count() + decoder.getActiveCount() + decoder.getQueue().size() >= 2) {
            fail(e, RecapUnavailableReason.BUSY, true); return;
        }
        var limits = RecapProtocol.LIMITS;
        try {
            e.transfer = new RecapTransfer(payload.key(), payload.revision(), generation, payload.hash(),
                payload.fragmentCount(), payload.totalBytes(), limits.maxFragments(), limits.maxFragmentBytes(),
                limits.maxTotalBytes(), System.nanoTime(), RecapRetryPolicy.TIMEOUT_NANOS);
            e.loadState = RecapLoadState.RECEIVING;
        } catch (IllegalArgumentException ex) { fail(e, RecapUnavailableReason.FAILED, true); }
    }
    public static void fragment(RecapFragmentPayload payload) {
        if (stopping) return;
        var e = get(payload.key());
        if (!matches(e, payload.revision(), payload.requestId()) || e.transfer == null || !e.transfer.matchesHash(payload.hash())) return;
        try {
            byte[] data = e.transfer.accept(payload.key(), payload.revision(), payload.hash(), payload.index(), payload.bytes(), System.nanoTime(), generation);
            if (data == null) return;
            e.transfer = null; e.loadState = RecapLoadState.DECODING;
            long connection = generation, token = ++e.decodeToken;
            var client = Minecraft.getInstance();
            var work = ClientDiagnostics.beginWork();
            e.decodeWork = work;
            decoder.execute(() -> {
                long started = System.nanoTime();
                MatchRecap decoded = null;
                RuntimeException failure = null;
                try {
                    decoded = RecapCodec.decode(data);
                    if (!decoded.matchId().equals(payload.key().matchId()) || decoded.revision() != payload.revision())
                        throw new IllegalArgumentException("Recap identity mismatch");
                } catch (RuntimeException invalid) { failure = invalid; }
                var result = decoded;
                var error = failure;

                try {
                    ClientDiagnostics.completeWork(
                        DiagnosticStage.RECAP_DECODE,
                        work,
                        data.length,
                        error == null ? WorkOutcome.COMPLETED : WorkOutcome.FAILED,
                        error == null ? null : DiagnosticFailurePoint.RECAP_DECODE,
                        error,
                        Map.of(),
                        Map.of("queue_wait_nanos", ClientDiagnostics.queueWaitNanos(work, started),
                            "execution_nanos", System.nanoTime() - started)
                    );
                } finally {
                    client.execute(() -> {
                        if (connection != generation
                                || get(payload.key()) != e
                                || e.decodeToken != token
                                || !matches(e, payload.revision(), payload.requestId())) {
                            return;
                        }

                        e.decodeWork = null;
                        if (error != null) {
                            fail(e, RecapUnavailableReason.FAILED, true);
                            return;
                        }

                        e.recap = result;
                        e.loadState = RecapLoadState.READY;
                        e.requestId = null;

                        if (e.automaticPresentation != null) {
                            e.automaticPresentation.contentReady();
                        }
                        applyLiveReceipt(e);
                    });
                }
            });
        } catch (RuntimeException ex) { fail(e, RecapUnavailableReason.FAILED, true); }
    }
    public static void unavailable(RecapUnavailablePayload payload) {
        var e = get(payload.key());
        if (!matches(e, payload.revision(), payload.requestId()) || e.recap != null) return;
        e.transfer = null; e.requestId = null; e.failureReason = payload.reason();
        switch (payload.reason()) {
            case NOT_READY, BUSY -> {
                e.loadState = payload.reason() == RecapUnavailableReason.NOT_READY ? RecapLoadState.PREPARING : RecapLoadState.RETRY_WAIT;
                e.retryAt = System.nanoTime() + RecapRetryPolicy.backoff(e.attempts);
            }
            default -> fail(e, payload.reason(), false);
        }
    }
    private static void fail(Entry e, RecapUnavailableReason reason, boolean retryable) {
        e.failureReason = reason; e.loadState = retryable ? RecapLoadState.FAILED_RETRYABLE : RecapLoadState.FAILED_FINAL;
        cancelDecode(e);
        e.transfer = null; e.requestId = null; e.decodeToken++;
        if (e.automaticPresentation != null) e.automaticPresentation.terminalFailure();
    }
    private static void request(Entry e) {
        e.requestId = UUID.randomUUID(); e.attempts++;
        e.loadState = RecapLoadState.REQUESTING;
        RecapDiagnostics.record(RecapDiagnostics.Event.RETRY, e.failureReason == null ? RecapDiagnostics.Reason.CONTENT : e.failureReason, e.attempts);
        ClientPlayNetworking.send(new RequestRecapPayload(e.header.key(), e.header.revision(), e.requestId));
    }
    public static void retry(RecapKey key) {
        var e = get(key);
        if (e == null || e.loadState != RecapLoadState.FAILED_RETRYABLE) return;
        e.started = System.nanoTime(); e.attempts = 0; request(e);
    }
    private static Entry automaticCandidate() {
        return entries.values().stream().filter(e -> e.automaticPresentation != null && e.automaticPresentation.pending())
            .max(Comparator.comparingLong(e -> e.header.completionSequence())).orElse(null);
    }
    public static boolean locked(RecapKey key) {
        var e = get(key);
        return e != null && e.automaticVisit && e.automaticPresentation != null && e.automaticPresentation.locked(e.page);
    }
    public static boolean requestUserClose(RecapKey key) {
        var e = get(key);
        if (e == null || !(Minecraft.getInstance().gui.screen() instanceof MatchRecapScreen screen)
                || !screen.key().equals(key) || !screen.allowedInCurrentRoom()) return false;
        if (!e.automaticVisit) return true;
        boolean acknowledged = e.automaticPresentation.acknowledge(e.page);
        if (acknowledged) RecapDiagnostics.record(RecapDiagnostics.Event.PRESENTATION, e.automaticPresentation.state(), 0);
        return acknowledged;
    }
    public static void tick() {
        var client = Minecraft.getInstance();
        long now = System.nanoTime();
        var screen = client.gui.screen();
        var room = ClientRoomState.view();
        for (var e : entries.values()) {
            var lease = e.automaticPresentation;
            if (lease != null && lease.pending() && (room == null || !room.roomEpoch().equals(e.header.key().roomEpoch())
                    || observedMatch != null && !observedMatch.equals(e.header.key().matchId()))) lease.cancel();
            if (e.recap == null && !e.failed()) {
                if (now - e.started >= RecapRetryPolicy.TIMEOUT_NANOS
                        || e.transfer != null && e.transfer.expired(now, generation)) fail(e, RecapUnavailableReason.FAILED, true);
                else if ((e.loadState == RecapLoadState.PREPARING || e.loadState == RecapLoadState.RETRY_WAIT)
                        && now >= e.retryAt && e.attempts < RecapRetryPolicy.MAX_ATTEMPTS) request(e);
            }
            if (lease == null) continue;
            boolean mainVisible = screen instanceof MatchRecapScreen main && main.key().equals(e.header.key()) && main.allowedInCurrentRoom();
            if (mainVisible && lease.state() == RecapPresentationLease.State.SUSPENDED && lease.shouldOpen(true)) lease.opened(true);
            if (!mainVisible) lease.suspended();
            lease.observe(now, e.page, mainVisible && e.recap != null);
        }
        if (screen instanceof RecapOwnedSurface owned && !owned.allowedInCurrentRoom()
                || screen instanceof RecapOwnedSurface owned2 && get(owned2.recapKey()) != null
                    && get(owned2.recapKey()).automaticVisit && get(owned2.recapKey()).automaticPresentation.state() == RecapPresentationLease.State.CANCELLED) {
            if (RoomNavigation.required()) RoomNavigation.openRoot(); else client.gui.setScreen(null);
            return;
        }
        var e = automaticCandidate();
        if (e == null || RoomNavigation.belongsToRecap(screen, e.header.key())) return;
        var ticket = returns.get(e.header.key().matchId());
        boolean returned = ticket != null && ticket.connectionGeneration() == generation;
        if (returned) e.automaticPresentation.returned();
        boolean usable = returned && client.player != null && client.level != null && client.getConnection() != null
            && room != null && room.roomEpoch().equals(e.header.key().roomEpoch())
            && activeMatch == null && !ClientMatchLifecycleState.returningToLobby()
            && (screen == null || screen instanceof PrivateRoomScreen || screen instanceof net.methanium.veiled.client.screen.book.screen.BookSurface);
        var reason = !returned ? RecapDiagnostics.Reason.RETURN : e.recap == null && !e.failed() ? RecapDiagnostics.Reason.CONTENT
            : usable ? null : RecapDiagnostics.Reason.DESTINATION;
        if (reason != e.deferredReason) {
            e.deferredReason = reason;
            if (reason != null) RecapDiagnostics.record(RecapDiagnostics.Event.DEFERRED, reason, 1);
        }
        if (e.automaticPresentation.shouldOpen(usable)) {
            e.automaticVisit = true;
            var main = new MatchRecapScreen(e.header.key()); client.gui.setScreen(main);
            if (client.gui.screen() == main) {
                e.automaticPresentation.opened(usable);
                RecapDiagnostics.record(RecapDiagnostics.Event.PRESENTATION, e.automaticPresentation.state(), e.gate().remainingNanos(e.page));
            }
        }
    }
    public static void openLast() { var e = latest(); if (e != null) open(e.header.key()); }
    public static void open(RecapKey key) {
        var e = get(key); if (e == null) return;
        e.returnToLetters = true;
        if (e.automaticPresentation != null && e.automaticPresentation.pending()) {
            // The envelope requests the existing automatic visit. It cannot release its gate.
            tick(); return;
        }
        e.automaticVisit = false;
        Minecraft.getInstance().gui.setScreen(new MatchRecapScreen(key));
    }
}
