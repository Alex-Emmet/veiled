package net.methanium.veiled.client.recap;

import net.methanium.veiled.client.session.*;
import net.methanium.veiled.client.setup.*;
import net.methanium.veiled.client.screen.setup.room.PrivateRoomScreen;
import net.methanium.veiled.client.screen.setup.room.RoomNavigation;

import net.methanium.veiled.client.recap.ClientRecapPageSession.ReferenceState;
import net.methanium.veiled.client.screen.recap.MatchRecapScreen;
import net.methanium.veiled.client.screen.recap.RecapOwnedSurface;

import java.util.*;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicLong;
import net.fabricmc.fabric.api.client.networking.v1.ClientPlayNetworking;
import net.methanium.veiled.client.session.ClientGameState;
import net.methanium.veiled.client.session.ClientMatchLifecycleState;
import net.methanium.veiled.client.setup.ClientRoomState;
import net.methanium.veiled.client.screen.*;
import net.methanium.veiled.network.payload.match.*;
import net.methanium.veiled.network.recap.*;
import net.methanium.veiled.presentation.recap.model.*;
import net.minecraft.client.Minecraft;

/** Connection-scoped state. Document verification and decoding leave the client thread. */
public final class ClientMatchRecapStore {
    public static final class Entry {
        public RecapAvailablePayload header;
        public MatchRecap recap;
        public RecapHistoryIndex historyIndex;
        private ClientRecapPageSession<RecapArchiveRow> pages;
        private long pageVersion;
        public RecapTransfer transfer;
        public RecapPresentationLease automaticPresentation;
        public RecapLoadState loadState = RecapLoadState.PREPARING;
        public RecapUnavailableReason failureReason;
        public RecapVisitGate.Page page = RecapVisitGate.Page.SUMMARY;
        public int summaryScroll;
        public long historyScroll;
        public Long historyAnchor;
        public Long selectedEvent;
        public int historyAnchorOffset;
        public boolean returnToLetters, automaticVisit;
        private boolean liveNotice;
        private UUID requestId;
        private int attempts;
        private long started = System.nanoTime(), retryAt, decodeToken;
        private RecapDecodeJob decodeJob;
        private RecapDiagnostics.Reason deferredReason;
        private Entry(RecapAvailablePayload header) { this.header = header; }
        public boolean failed() { return loadState.failed(); }
        public RecapVisitGate gate() { return automaticPresentation == null ? null : automaticPresentation.gate(); }
        public UUID requestId() { return requestId; }
        public boolean paged() { return pages != null; }
        public boolean historyAvailable() { return pages != null && pages.available(RecapArchiveSection.TIMELINE); }

        public void loadHistory() {
            if (pages != null && pages.window(RecapArchiveSection.TIMELINE).isEmpty()) {
                pages.load(RecapArchiveSection.TIMELINE, 16);
            }
        }

        public void loadMore() {
            if (pages == null) return;
            pages.load(page == RecapVisitGate.Page.SUMMARY ? RecapArchiveSection.SUBTITLES : RecapArchiveSection.TIMELINE, 16);
        }

        public void loadPrevious() {
            if (pages != null) {
                pages.loadPrevious(page == RecapVisitGate.Page.SUMMARY ? RecapArchiveSection.SUBTITLES : RecapArchiveSection.TIMELINE, 16);
            }
        }

        public void seekEvidence(List<Long> facts) {
            if (pages == null || facts.isEmpty()) return;
            String query = facts.stream().limit(16).map(String::valueOf).collect(java.util.stream.Collectors.joining(","));
            pages.seekTimeline("facts:" + query);
        }

        public boolean hasEventDetails(long rowId) {
            var row = timeline(rowId);
            return row != null && (row.hasDetails() || row.nominationId().isPresent());
        }

        public ReferenceState loadEvent(long rowId) {
            if (pages == null) return ReferenceState.PRESENT;
            var row = timeline(rowId);
            var sections = new ArrayList<RecapArchiveSection>();
            if (row == null || row.hasDetails()) sections.add(RecapArchiveSection.TIMELINE_DETAILS);
            if (row == null || row.hasEvidence()) sections.add(RecapArchiveSection.TIMELINE_EVIDENCE);
            if (row == null || row.nominationId().isPresent()) {
                sections.add(RecapArchiveSection.BALLOT_VOTERS);
                sections.add(RecapArchiveSection.BALLOT_REASONS);
            }

            boolean present = false;
            boolean loading = false;
            for (var section : sections) {
                var state = pages.reference(section, Long.toString(rowId));
                if (state == ReferenceState.FAILED) return state;
                present |= state == ReferenceState.PRESENT;
                loading |= state == ReferenceState.LOADING || state == ReferenceState.NOT_REQUESTED;
            }
            if (loading) return ReferenceState.LOADING;
            return present ? ReferenceState.PRESENT : ReferenceState.ABSENT;
        }

        public void retryEvent(long rowId) {
            if (pages == null) return;
            String id = Long.toString(rowId);
            for (var section : List.of(RecapArchiveSection.TIMELINE_DETAILS, RecapArchiveSection.TIMELINE_EVIDENCE,
                    RecapArchiveSection.BALLOT_VOTERS, RecapArchiveSection.BALLOT_REASONS)) {
                pages.retryReference(section, id);
            }
        }

        private RecapArchiveRow.Timeline timeline(long id) {
            if (pages == null) return null;
            for (var item : pages.window(RecapArchiveSection.TIMELINE)) {
                var row = (RecapArchiveRow.Timeline) item.value();
                if (row.rowId() == id) return row;
            }
            return null;
        }

        public ReferenceState loadReference(RecapArchiveSection section, String identity) {
            return pages == null ? ReferenceState.ABSENT : pages.reference(section, identity);
        }

        public void retryReference(RecapArchiveSection section, String identity) {
            if (pages != null) pages.retryReference(section, identity);
        }

        public RecapArchiveRow reference(RecapArchiveSection section, String identity) {
            if (pages == null) return null;
            var rows = pages.resolved(section, identity);
            return rows.isEmpty() ? null : rows.getFirst().value();
        }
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
    private static final AtomicLong decodeBytes = new AtomicLong();
    private static final long MAX_DECODE_BYTES = 4L * RecapProtocol.LIMITS.maxTotalBytes();
    private static final ThreadPoolExecutor decoder = new ThreadPoolExecutor(1, 1, 0, TimeUnit.SECONDS,
        new ArrayBlockingQueue<>(1), runnable -> {
            var thread = new Thread(runnable, "Veiled-Recap-Decoder"); thread.setDaemon(true); return thread;
        }, new ThreadPoolExecutor.AbortPolicy()) {
            @Override protected void terminated() { decoderStopped.complete(null); }
        };
    private ClientMatchRecapStore() {}

    public static CompletableFuture<Void> quiesce() {
        if (stopping) return CompletableFuture.allOf(decoderStopped, ClientRecapPageReader.quiesce());
        stopping = true;
        try { clear(); }
        finally { decoder.shutdownNow().forEach(job -> ((RecapDecodeJob) job).releaseInput()); }
        return CompletableFuture.allOf(decoderStopped, ClientRecapPageReader.quiesce());
    }

    private static void cancelDecode(Entry entry) {
        var job = entry.decodeJob;
        entry.decodeJob = null;
        if (job == null) return;

        job.cancel();
        if (decoder.remove(job)) job.releaseInput();
    }

    static void releaseDecodeBytes(long charge) {
        decodeBytes.addAndGet(-charge);
    }

    private static void discardTransfer(Entry entry) {
        var transfer = entry.transfer;
        entry.transfer = null;
        if (transfer != null) releaseDecodeBytes(2L * transfer.totalBytes());
    }

    public static void clear() {
        entries.values().forEach(ClientMatchRecapStore::invalidate);
        entries.clear(); returns.clear(); observedMatch = null; activeMatch = null; liveReceipt = null; generation++;
    }
    private static void discardWork(Entry e) {
        cancelDecode(e);
        discardTransfer(e);
        closePages(e);
    }

    private static void invalidate(Entry e) {
        discardWork(e);
        e.decodeToken++; e.requestId = null;
        if (e.automaticPresentation != null) e.automaticPresentation.cancel();
    }
    public static long generation() { return generation; }
    public static long resourceGeneration() { return resourceGeneration; }
    public static void resourcesChanged() { resourceGeneration++; }
    public static void awaiting(UUID match) {
        var live = currentMatch();
        if (match != null && (live == null || live.equals(match))) {
            observedMatch = match;
            entries.values().forEach(ClientMatchRecapStore::prepareAutomaticPresentation);
        }
    }
    public static void lifecycleAccepted(MatchLifecyclePayload payload) {
        if (payload.matchId().equals(new UUID(0, 0))) return;
        if (payload.lifecycle() == MatchClientLifecycle.ACTIVE) {
            observedMatch = payload.matchId(); activeMatch = payload.matchId();
            if (liveReceipt != null && !liveReceipt.key().matchId().equals(payload.matchId())) liveReceipt = null;
            returns.keySet().removeIf(id -> !id.equals(observedMatch));
            for (var e : entries.values()) if (!e.header.key().matchId().equals(observedMatch)
                    && e.automaticPresentation != null) e.automaticPresentation.cancel();
        } else if (payload.lifecycle() == MatchClientLifecycle.GAME_END) {
            observedMatch = payload.matchId(); activeMatch = null;
            entries.values().forEach(ClientMatchRecapStore::prepareAutomaticPresentation);
        }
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
        if (e == null || liveReceipt == null || e.gate() == null || e.recap == null || e.paged()
                || !e.header.key().equals(liveReceipt.key()) || e.header.revision() != liveReceipt.revision()) return;
        net.methanium.veiled.presentation.recap.ending.MatchEndPlan expected;
        try { expected = net.methanium.veiled.presentation.recap.ending.MatchEndPlan.prepare(e.recap); }
        catch (IllegalArgumentException invalid) { liveReceipt = null; return; }
        if (!expected.complete() || !expected.contentHash().equals(liveReceipt.contentHash())
                || !expected.recap().equals(liveReceipt.recap())) return;
        e.gate().creditSummary();
        liveReceipt = null;
    }

    private static void prepareAutomaticPresentation(Entry entry) {
        if (!entry.liveNotice || !entry.header.key().matchId().equals(observedMatch)
                || entry.automaticPresentation != null) return;
        entry.automaticPresentation = new RecapPresentationLease(new RecapVisitGate(
            settings().summaryMinimumDisplay(), settings().historyMinimumDisplay(), true));
        if (entry.failed()) entry.automaticPresentation.terminalFailure();
        else if (entry.recap != null && (entry.pages == null || entry.pages.available(RecapArchiveSection.TITLE)
                && entry.pages.available(RecapArchiveSection.SUBTITLES))) {
            entry.automaticPresentation.contentReady();
        }
        applyLiveReceipt(entry);
    }
    public static Entry latest() { return entries.values().stream().max(Comparator.comparingLong(e -> e.header.completionSequence())).orElse(null); }

    public static void available(RecapAvailablePayload payload) {
        var e = entries.get(payload.key());
        if (e != null && e.header.revision() > payload.revision()) return;
        if (e == null) { e = new Entry(payload); entries.put(payload.key(), e); }
        else if (e.header.revision() < payload.revision()) {
            discardWork(e);
            e.decodeToken++; e.requestId = null; e.recap = null;
            e.historyIndex = null;
            e.historyAnchor = null;
            e.historyAnchorOffset = 0;
            e.historyScroll = 0;
            e.summaryScroll = 0;
            e.selectedEvent = null;
            e.attempts = 0; e.loadState = RecapLoadState.PREPARING;
            e.failureReason = null; e.retryAt = 0;
            e.started = System.nanoTime();
            if (e.automaticPresentation != null) e.automaticPresentation.contentPending();
        } else if (!e.header.historyReady() && payload.historyReady() && e.recap == null) {
            e.attempts = 0;
            e.retryAt = 0;
            e.started = System.nanoTime();
        }
        e.header = payload;
        if (payload.purpose() == RecapDeliveryPurpose.LIVE_MATCH_END) e.liveNotice = true;
        prepareAutomaticPresentation(e);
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

    public static void archiveManifest(RecapArchiveManifestPayload payload) {
        var attempt = payload.attempt();
        var entry = get(attempt.key());
        if (stopping || !matches(entry, attempt.revision(), attempt.request()) || entry.loadState != RecapLoadState.REQUESTING) return;
        if (payload.winner() != entry.header.winningTeam() || payload.aborted() != entry.header.aborted()
                || payload.personalResult() != entry.header.personalResult()) {
            fail(entry, RecapUnavailableReason.FAILED, true);
            return;
        }

        entry.pages = new ClientRecapPageSession<>(payload, RecapArchiveRecords::read);
        entry.pages.load(RecapArchiveSection.TITLE, 1);
        entry.pages.load(RecapArchiveSection.ENDING_RULES, 32);
        entry.pages.load(RecapArchiveSection.SUBTITLES, 16);
        entry.pages.load(RecapArchiveSection.PLAYERS, 32);
        entry.pages.load(RecapArchiveSection.ROLES, 32);
        entry.pages.load(RecapArchiveSection.SETTINGS, 32);
        if (entry.page == RecapVisitGate.Page.HISTORY && entry.historyAnchor != null) {
            entry.pages.seekTimeline(Long.toString(entry.historyAnchor));
        }
        if (entry.selectedEvent != null) entry.loadEvent(entry.selectedEvent);
        applyPages(entry);
        entry.loadState = RecapLoadState.READY;
    }

    public static void archivePage(RecapArchivePagePayload payload) {
        var entry = get(payload.address().attempt().key());
        if (entry != null && entry.pages != null) entry.pages.receive(payload);
    }

    private static void applyPages(Entry entry) {
        entry.recap = PagedRecapProjection.project(entry.pages);
        entry.historyIndex = new RecapHistoryIndex(entry.recap);
        entry.pageVersion = entry.pages.version();
        if (entry.automaticPresentation != null && entry.pages.available(RecapArchiveSection.TITLE)
                && entry.pages.available(RecapArchiveSection.SUBTITLES)) {
            entry.automaticPresentation.contentReady();
        }
    }

    private static void closePages(Entry entry) {
        if (entry.pages == null) return;
        entry.pages.close();
        entry.pages = null;
    }
    public static void manifest(RecapManifestPayload payload) {
        var e = get(payload.key());
        if (stopping || !matches(e, payload.revision(), payload.requestId()) || e.loadState != RecapLoadState.REQUESTING) return;

        long charge = 2L * payload.totalBytes();
        if (decodeBytes.get() + charge > MAX_DECODE_BYTES) {
            retryBusy(e);
            return;
        }

        var limits = RecapProtocol.LIMITS;
        try {
            e.transfer = new RecapTransfer(payload.key(), payload.revision(), generation, payload.hash(),
                payload.fragmentCount(), payload.totalBytes(), limits.maxFragments(), limits.maxFragmentBytes(),
                limits.maxTotalBytes(), System.nanoTime(), RecapRetryPolicy.TIMEOUT_NANOS);
            decodeBytes.addAndGet(charge);
            e.loadState = RecapLoadState.RECEIVING;
        } catch (IllegalArgumentException ex) {
            fail(e, RecapUnavailableReason.FAILED, true);
        }
    }

    public static void fragment(RecapFragmentPayload payload) {
        if (stopping) return;
        var e = get(payload.key());
        var transfer = e == null ? null : e.transfer;
        if (!matches(e, payload.revision(), payload.requestId()) || transfer == null || !transfer.matchesHash(payload.hash())) return;

        RecapTransfer.Sealed sealed;
        try {
            sealed = transfer.accept(payload.key(), payload.revision(), payload.hash(), payload.index(), payload.bytes(),
                System.nanoTime(), generation);
        } catch (IllegalArgumentException | IllegalStateException invalid) {
            fail(e, RecapUnavailableReason.FAILED, true);
            return;
        }

        if (sealed == null) return;
        e.transfer = null;
        e.loadState = RecapLoadState.DECODING;
        startDecode(e, payload.key(), payload.revision(), payload.requestId(), 2L * transfer.totalBytes(), sealed);
    }

    private static void startDecode(Entry e, RecapKey key, long revision, UUID requestId, long charge, RecapTransfer.Sealed sealed) {
        long connection = generation;
        long token = ++e.decodeToken;
        var client = Minecraft.getInstance();
        var job = new RecapDecodeJob(key, revision, charge, sealed, (result, error) -> {
            if (connection != generation) return;
            client.execute(() -> {
                if (connection != generation || get(key) != e || e.decodeToken != token || !matches(e, revision, requestId)) {
                    return;
                }

                e.decodeJob = null;
                if (error != null) {
                    fail(e, RecapUnavailableReason.FAILED, true);
                    return;
                }

                e.recap = result.recap();
                e.historyIndex = result.index();
                e.loadState = RecapLoadState.READY;
                e.requestId = null;
                if (e.automaticPresentation != null) e.automaticPresentation.contentReady();
                applyLiveReceipt(e);
            });
        });

        e.decodeJob = job;
        try {
            decoder.execute(job);
        } catch (RejectedExecutionException busy) {
            e.decodeJob = null;
            job.cancel();
            job.releaseInput();
            retryBusy(e);
        }
    }

    private static void retryBusy(Entry entry) {
        if (entry.attempts >= RecapRetryPolicy.MAX_ATTEMPTS) {
            fail(entry, RecapUnavailableReason.BUSY, true);
            return;
        }

        entry.requestId = null;
        entry.failureReason = RecapUnavailableReason.BUSY;
        entry.loadState = RecapLoadState.RETRY_WAIT;
        entry.retryAt = System.nanoTime() + RecapRetryPolicy.backoff(entry.attempts);
    }

    public static void unavailable(RecapUnavailablePayload payload) {
        var e = get(payload.key());
        if (matches(e, payload.revision(), payload.requestId()) && e.paged()) {
            if (payload.reason() == RecapUnavailableReason.EXPIRED) {
                e.recap = null;
                e.historyIndex = null;
            }
            fail(e, payload.reason(), payload.reason() != RecapUnavailableReason.EXPIRED);
            return;
        }
        if (!matches(e, payload.revision(), payload.requestId()) || e.recap != null) return;
        discardWork(e);
        e.requestId = null; e.failureReason = payload.reason();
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
        discardWork(e);
        e.requestId = null; e.decodeToken++;
        if (e.automaticPresentation != null) e.automaticPresentation.terminalFailure();
    }
    private static void request(Entry e) {
        if (!ClientPlayNetworking.canSend(RequestRecapPayload.TYPE)) return;
        if (e.failed()) {
            e.recap = null;
            e.historyIndex = null;
        }
        e.requestId = UUID.randomUUID(); e.attempts++;
        e.loadState = RecapLoadState.REQUESTING;
        if (e.automaticPresentation != null) e.automaticPresentation.contentPending();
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
        if (client.getConnection() == null) return;
        long now = System.nanoTime();
        var screen = client.gui.screen();
        var room = ClientRoomState.view();
        for (var e : entries.values()) {
            if (e.pages != null) {
                e.pages.tick();
                if (e.pages.restart()) {
                    closePages(e);
                    e.recap = null;
                    e.historyIndex = null;
                    e.attempts = 0;
                    e.loadState = RecapLoadState.RETRY_WAIT;
                    e.retryAt = now + RecapRetryPolicy.backoff(1);
                    e.started = now;
                    e.requestId = null;
                    if (e.automaticPresentation != null) e.automaticPresentation.contentPending();
                } else if (e.pages.failed()) fail(e, RecapUnavailableReason.FAILED, true);
                else if (e.pages.version() != e.pageVersion) applyPages(e);
            }
            var lease = e.automaticPresentation;
            if (lease != null && lease.pending() && (room != null && !room.roomEpoch().equals(e.header.key().roomEpoch())
                    || observedMatch != null && !observedMatch.equals(e.header.key().matchId()))) lease.cancel();
            if (e.recap == null && !e.failed()) {
                if (e.transfer != null ? e.transfer.expired(now, generation)
                        : e.loadState != RecapLoadState.DECODING && now - e.started >= RecapRetryPolicy.TIMEOUT_NANOS)
                    fail(e, RecapUnavailableReason.FAILED, true);
                else if ((e.loadState == RecapLoadState.PREPARING || e.loadState == RecapLoadState.RETRY_WAIT)
                        && now >= e.retryAt && e.attempts < RecapRetryPolicy.MAX_ATTEMPTS) request(e);
            }
            if (lease == null) continue;
            boolean mainVisible = screen instanceof MatchRecapScreen main && main.key().equals(e.header.key()) && main.allowedInCurrentRoom();
            if (mainVisible && lease.state() == RecapPresentationLease.State.SUSPENDED && lease.shouldOpen(true)) lease.opened(true);
            if (!mainVisible) lease.suspended();
            boolean pageReady = e.recap != null && (e.pages == null || (e.page == RecapVisitGate.Page.SUMMARY
                ? e.pages.available(RecapArchiveSection.TITLE) && e.pages.available(RecapArchiveSection.SUBTITLES)
                : e.pages.available(RecapArchiveSection.TIMELINE)));
            lease.observe(now, e.page, mainVisible && pageReady);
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
