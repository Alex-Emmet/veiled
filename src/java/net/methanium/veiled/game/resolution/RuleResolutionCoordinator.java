package net.methanium.veiled.game.resolution;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.DeathCause;
import net.methanium.veiled.game.action.AbilityResolution;
import net.methanium.veiled.game.event.AutomaticDispatchCursor;
import net.methanium.veiled.game.event.GameEvent;

public final class RuleResolutionCoordinator {
    private final GameSession session;
    private boolean abandoned;
    private final ResolutionLimits limits;
    private final Deque<List<GameEvent>> eventBatches = new ArrayDeque<>();
    private record PendingEffects(List<AbilityResolution> results, DeathCause cause) {}
    private final Deque<PendingEffects> pendingEffects = new ArrayDeque<>();

    public void enqueueResolutions(List<AbilityResolution> results, DeathCause cause) {
        if (abandoned || results.isEmpty() || status == ResolutionStatus.FAILED) return;
        pendingEffects.addLast(new PendingEffects(List.copyOf(results), cause));
        unsettled();
    }
    public void cancelPendingResolutions() { pendingEffects.clear(); }
    public void abandonForGameEnd() {
        session.nightContinuations().clear();
        session.nightResponses().clear();
        abandoned = true;
        eventBatches.clear();
        pendingEffects.clear();
        promptCandidates.clear();
        cursor = null;
        status = ResolutionStatus.STABLE;
        failure = null;
        settled = true;
    }
    private final List<GameEvent> promptCandidates = new java.util.ArrayList<>();
    private AutomaticDispatchCursor cursor;
    private boolean pumping;
    private boolean driving;
    private boolean notifying;
    private boolean settled = true;
    private long budgetTick = Long.MIN_VALUE;
    private long candidatesThisTick;
    private long cascadeCandidates;
    private long cascadeEvents;
    private ResolutionStatus status = ResolutionStatus.STABLE;
    private String failure;
    private String lastCandidate = "none";

    public RuleResolutionCoordinator(GameSession session) { this(session, ResolutionLimits.configured()); }

    public RuleResolutionCoordinator(GameSession session, ResolutionLimits limits) {
        this.session = session;
        this.limits = limits;
    }

    public ResolutionStatus status() { return status; }
    public String failure() { return failure; }
    public long cascadeCandidates() { return cascadeCandidates; }
    public long cascadeEvents() { return cascadeEvents; }
    public int pendingBatches() { return eventBatches.size(); }

    public void enqueueBatch(List<GameEvent> events) {
        if (abandoned || events.isEmpty() || status == ResolutionStatus.FAILED) return;
        unsettled();
        if (events.size() > limits.maxEventsPerCascade() - cascadeEvents) {
            fail("EVENT_LIMIT_EXCEEDED:" + events.getFirst());
            return;
        }
        cascadeEvents += events.size();
        eventBatches.addLast(List.copyOf(events));
    }

    private void unsettled() {
        if (settled) {
            if (!driving) {
                cascadeCandidates = 0;
                cascadeEvents = 0;
            }
            settled = false;
        }
        status = ResolutionStatus.RUNNING;
    }

    public boolean blocked() { return status == ResolutionStatus.FAILED || session.prompts().hasPending(); }

    public boolean stable() {
        return status != ResolutionStatus.FAILED && !pumping && cursor == null && eventBatches.isEmpty()
            && promptCandidates.isEmpty() && pendingEffects.isEmpty() && !session.prompts().hasPending() && !session.execution().hasPending();
    }

    public void pump() { pumpForTick(session.currentTick()); }

    public void pumpForTick(long tick) {
        if (abandoned || driving || pumping || notifying || blocked()) return;
        driving = true;
        try {
            session.views().mutate(() -> {
                do {
                    pumpSlice(tick);
                } while (!blocked() && status == ResolutionStatus.RUNNING);
            });
        } finally {
            driving = false;
        }
    }

    private void pumpSlice(long tick) {
        if (budgetTick != tick) {
            budgetTick = tick;
            candidatesThisTick = 0;
        }
        pumping = true;
        try {
            while (!abandoned && status != ResolutionStatus.FAILED) {
                if (cursor == null && !eventBatches.isEmpty()) {
                    List<GameEvent> events = eventBatches.removeFirst();
                    promptCandidates.addAll(events);
                    cursor = session.events().automaticCursor(events);
                }
                if (cursor != null) {
                    while (status != ResolutionStatus.FAILED && cursor.hasNext()) {
                        if (cascadeCandidates >= limits.maxCandidatesPerCascade()) {
                            fail("CANDIDATE_LIMIT_EXCEEDED:" + lastCandidate);
                            return;
                        }
                        if (candidatesThisTick >= limits.maxCandidatesPerTick()) {
                            status = ResolutionStatus.DEFERRED;
                            return;
                        }
                        candidatesThisTick++;
                        cascadeCandidates++;
                        cursor.step();
                        if (abandoned) return;
                        lastCandidate = cursor.position();
                    }
                    if (status == ResolutionStatus.FAILED) return;
                    var results = cursor.completedResults();
                    cursor = null;
                    apply(results);
                    continue;
                }
                if (!promptCandidates.isEmpty()) {
                    var candidates = List.copyOf(promptCandidates);
                    promptCandidates.clear();
                    var prompts = session.events().collectPrompts(candidates);
                    if (!prompts.isEmpty()) {
                        session.prompts().openBatch(prompts);
                        status = ResolutionStatus.WAITING_FOR_PROMPT;
                        session.views().publishAll();
                        return;
                    }
                }
                if (session.execution().hasPending()) {
                    unsettled();
                    enqueueBatch(session.execution().drainResolved());
                    continue;
                }
                if (!pendingEffects.isEmpty()) {
                    var pending = pendingEffects.removeFirst();
                    enqueueBatch(session.effects().apply(pending.results(), pending.cause()).producedEvents());
                    continue;
                }
                var continuations = session.nightContinuations().takeReadyPromptBatch();
                if (!continuations.isEmpty()) {
                    session.prompts().openBatch(continuations);
                    status = ResolutionStatus.WAITING_FOR_PROMPT;
                    session.views().publishAll();
                    return;
                }
                status = ResolutionStatus.STABLE;
                break;
            }
        } catch (RuntimeException exception) {
            fail("DISPATCH_FAILED:" + (cursor == null ? "effects" : cursor.position()) + ":" + exception);
        } finally {
            pumping = false;
        }
        if (stable() && !settled) {
            settled = true;
            notifying = true;
            try {
                session.onResolutionStable();
            } finally {
                notifying = false;
            }
        }
    }

    private void fail(String reason) {
        status = ResolutionStatus.FAILED;
        failure = reason;
        session.audit("resolution_failed", reason + ":events=" + cascadeEvents + ":candidates=" + cascadeCandidates);
        System.getLogger(RuleResolutionCoordinator.class.getName()).log(System.Logger.Level.ERROR,
            "Match " + session.matchId() + " rule resolution failed: " + failure);
    }

    public void completePromptLayer(List<AbilityResolution> prompted) {
        if (abandoned || status == ResolutionStatus.FAILED) return;
        session.views().mutate(() -> {
            unsettled();
            apply(prompted);
            pump();
        });
    }

    public void apply(List<AbilityResolution> results) {
        if (abandoned || status == ResolutionStatus.FAILED) return;
        var applied = session.effects().apply(results, DeathCause.ABILITY);
        enqueueBatch(applied.producedEvents());
    }
}
