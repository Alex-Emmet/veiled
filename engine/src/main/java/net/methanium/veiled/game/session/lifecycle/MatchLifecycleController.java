package net.methanium.veiled.game.session.lifecycle;

import java.util.EnumMap;
import net.methanium.veiled.debug.performance.PerformanceStage;
import net.methanium.veiled.debug.performance.PerformanceTimer;
import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.contract.PhasePreparationRequest;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.meeting.MeetingState;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;
import net.methanium.veiled.game.participant.admin.AdminActor;
import net.methanium.veiled.game.participant.admin.MatchClock;
import net.methanium.veiled.game.participant.admin.AdminResult;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.ending.MatchEndPreparation;
import net.methanium.veiled.game.session.ending.MatchEndSchedule;

public final class MatchLifecycleController {
    private final GameSession session;
    private final NightResolver nightResolver;
    private final PhaseController phases;
    private final MatchClock clock = new MatchClock();
    private long currentTick;
    private int round;
    private boolean finished;
    private boolean livePreparationStarted;
    private TerminalEntryProgress terminalEntry;
    private final EnumMap<Transition, Occurrence> pending = new EnumMap<>(Transition.class);
    private PendingMeeting pendingMeeting;
    private final NightLifecycle night;
    private final MorningLifecycle morning;
    private final MatchMovementLifecycle movement;
    private PhasePreparationRequest initialNightReservation;
    private PhasePreparationRequest phasePreparation;
    private long preparationSequence;

    private enum ExitSettlement { READY, WAITING, ABANDONED }
    private enum Transition { INITIAL_NIGHT, FINISH_EVENING, FINISH_MEETING, FREE_DAY }
    private record Occurrence(MatchPhase phase, long revision) {}
    private record PendingMeeting(Occurrence source, long carriedDayTicks, boolean immediate) {}

    public net.methanium.veiled.game.mechanics.action.night.NightPreparation nightPreparation() { return night.preparation(); }

    public MatchLifecycleController(GameSession session, NightResolver nightResolver) {
        this.session = session;
        this.nightResolver = nightResolver;
        this.night = new NightLifecycle(session, nightResolver);
        this.morning = new MorningLifecycle(session);
        this.movement = new MatchMovementLifecycle(session);
        this.phases = new PhaseController((previous, next, tick) -> {
            session.ledger().causalFact(new net.methanium.veiled.game.history.FactContext(round, next, tick),
                new net.methanium.veiled.game.history.PhaseTransitionRecord(previous, next));
            session.audit("phase", previous + "->" + next);
        });
    }

    public MatchPhase phase() { return phases.phase(); }
    public boolean phasePreparationPending() { return phasePreparation != null; }
    public MatchPhase portalPhase() {
        if (phasePreparation != null) return phasePreparation.target();
        return initialNightReservation == null ? phase() : initialNightReservation.target();
    }
    public int round() { return round; }
    public long currentTick() { return currentTick; }
    public boolean finished() { return finished; }
    public boolean deadlineExpired() { return phases.expired(currentTick); }

    public long phaseTicksRemaining() {
        if (phase() == MatchPhase.NIGHT_SELECTION || phase() == MatchPhase.NIGHT_RESOLUTION) return -1L;
        if (phase() == MatchPhase.GAME_END && phases.endTick() == Long.MAX_VALUE) return -1L;
        return phase() == MatchPhase.MEETING
            ? session.meeting().remainingTicks(currentTick) : phases.remaining(currentTick);
    }

    public long nightMinimumTicksRemaining() {
        return phase() != MatchPhase.NIGHT_SELECTION ? 0L : night.minimumTicksRemaining(currentTick);
    }

    public net.methanium.veiled.game.participant.admin.AdminResult extendDiscussion(long ticks,
            net.methanium.veiled.game.participant.admin.AdminActor actor) {
        if (!session.resolution().stable()) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.LOCKED, "resolution_unsettled");
        if (ticks <= 0) return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
            net.methanium.veiled.game.participant.admin.AdminResult.Code.INVALID, "invalid_duration");
        long before = phaseTicksRemaining();
        try {
            if (phase() == MatchPhase.FREE_DAY) phases.extendDeadline(ticks);
            else if (phase() == MatchPhase.MEETING && session.meeting().state()
                    == net.methanium.veiled.game.mechanics.meeting.MeetingState.DISCUSSION) session.meeting().extendDiscussion(ticks);
            else return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
                net.methanium.veiled.game.participant.admin.AdminResult.Code.UNAVAILABLE, "unsupported_timer");
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            return net.methanium.veiled.game.participant.admin.AdminResult.rejected(
                net.methanium.veiled.game.participant.admin.AdminResult.Code.INVALID, "invalid_duration");
        }
        session.audit("admin_time_add", actor + ":" + before + ":" + phaseTicksRemaining());
        session.views().publishAll();
        return net.methanium.veiled.game.participant.admin.AdminResult.applied("discussion_extended");
    }

    public long sampledServerTick() { return clock.sampledServerTick(); }
    public boolean paused() { return clock.paused(); }

    public void sampleMatchClock(long tick) {
        if (!clock.initialized()) clock.initialize(tick);
        currentTick = clock.sample(tick);
    }

    public boolean canPause() {
        return !finished() && !phasePreparationPending() && session.resolution().stable()
            && session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.STABLE
            && (phase() == MatchPhase.FREE_DAY || phase() == MatchPhase.NIGHT_SELECTION && !session.actions().inputsFrozen()
                || phase() == MatchPhase.MEETING && session.meeting().state() == MeetingState.DISCUSSION);
    }

    public AdminResult setPaused(boolean paused, long tick, AdminActor actor) {
        session.host().requireOwnerThread();
        if (paused == paused()) {
            sampleMatchClock(tick);
            return AdminResult.unchanged("pause_unchanged");
        }
        if (paused && !canPause()) return AdminResult.rejected(AdminResult.Code.LOCKED, "pause_boundary_required");
        if (paused) clock.pause(tick);
        else clock.resume(tick);
        currentTick = clock.now();
        session.audit(paused ? "admin_pause" : "admin_resume", actor.toString());
        session.views().publishAll();
        return AdminResult.applied(paused ? "match_paused" : "match_resumed");
    }

    public void leavePauseForGameEnd() {
        if (clock.initialized() && paused()) {
            clock.resume(clock.sampledServerTick());
            currentTick = clock.now();
        }
    }

    public void advanceRound() { session.ledger().advanceMeetingRound(++round); }
    public void queueMorningObservation(Observation observation) { session.schedule().observe(observation); }
    public void clearTransientState() {
        nightResolver.reset();
        session.nightResponses().clear();
        session.nightContinuations().clear();
        session.schedule().clear();
        session.nightDeferrals().clear();
        session.resolution().cancelPendingResolutions();
    }

    public void beginInitialNight() {
        if (!session.resolution().stable()) {
            retain(Transition.INITIAL_NIGHT, occurrence());
            return;
        }
        startNight();
    }

    public PhasePreparationRequest reserveInitialNightPreparation() {
        if (phase() != MatchPhase.STARTING) throw new IllegalStateException("Initial night has already begun");
        if (initialNightReservation == null) initialNightReservation = nightPreparationRequest(occurrence());
        return initialNightReservation;
    }

    private PhasePreparationRequest nightPreparationRequest(Occurrence source) {
        preparationSequence = Math.incrementExact(preparationSequence);
        return new PhasePreparationRequest(session.matchId(), source.phase(), source.revision(),
            MatchPhase.NIGHT_SELECTION, preparationSequence);
    }

    public void beginFreeDayForTesting(long tick) {
        currentTick = tick;
        phases.begin(MatchPhase.FREE_DAY, tick, session.config().freeDayTicks());
        session.meeting().beginFreeDay();
    }

    public void beginMeetingForTesting(long tick) {
        currentTick = tick;
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
    }

    public void advanceGameEndClock(long tick, boolean awaitingActivation) {
        if (awaitingActivation || session.phase() != MatchPhase.GAME_END || session.finished()) return;
        sampleMatchClock(tick);
        long matchTick = clock.now();
        clock.resume(tick);
        tick(matchTick);
    }

    public void tick(long tick) {
        try (var ignored = PerformanceTimer.start(PerformanceStage.MATCH_LIFECYCLE)) {
            tickPhases(tick);
        }
    }

    private void tickPhases(long tick) {
        currentTick = tick;
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        if (session.outcome() == null) session.positionController().tick(tick);
        if (session.outcome() == null && session.prompts().tick(tick) && !morning.active()) session.views().publishAll();
        if (session.outcome() == null && session.choices().tick(tick) && !morning.active()) session.views().publishAll();
        session.resolution().pumpForTick(tick);
        nightResolver.resumePendingEvaluation(tick);
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        if (morning.active()
                && session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED)
            throw new IllegalStateException("Morning rule resolution failed");
        if (!session.resolution().stable()) return;
        if (morning.active()) {
            continueMorning();
            return;
        }
        if (session.outcome() == null) session.schedule().advanceOccurrence();
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        if (!session.resolution().stable()) return;

        if (resumeTransition(tick)) return;
        switch (phase()) {
            case MORNING -> tickMorning(tick);
            case FREE_DAY -> tickFreeDay(tick);
            case MEETING -> session.meeting().tick(tick);
            case RETURN_HOME -> tickReturnHome(tick);
            case NIGHT_SELECTION -> tickNightSelection(tick);
            case NIGHT_RESOLUTION -> resolveNight();
            case GAME_END -> tickGameEnd(tick);
        }
    }

    private void startNight() {
        var source = occurrence();
        var exit = settleLeavingPhase(source, MatchPhase.NIGHT_SELECTION);
        if (exit == ExitSettlement.WAITING) retain(Transition.INITIAL_NIGHT, source);
        if (exit != ExitSettlement.READY) return;
        var reservation = initialNightReservation;
        if (reservation != null && !source.equals(new Occurrence(reservation.source(), reservation.sourceRevision())))
            cancelInitialNightReservation();
        var request = initialNightReservation == null ? nightPreparationRequest(source) : initialNightReservation;
        initialNightReservation = null;
        clock.holdPreparation(sampledServerTick());
        phasePreparation = request;
        try { session.host().beginPhasePreparation(request); }
        catch (RuntimeException failure) { throw failPhasePreparation(failure); }
        advancePhasePreparation();
    }

    public void advancePhasePreparation() {
        var request = phasePreparation;
        if (request == null) return;
        boolean current = stillOwnsTransition(new Occurrence(request.source(), request.sourceRevision()));
        try { if (current && !session.host().phasePrepared(request)) return; }
        catch (RuntimeException failure) { throw failPhasePreparation(failure); }
        finishPhasePreparation(current);
        if (current) {
            phases.beginOpenEnded(MatchPhase.NIGHT_SELECTION, currentTick);
            night.start(currentTick);
        }
    }

    private void finishPhasePreparation(boolean committed) {
        if (phasePreparation == null) return;
        session.host().finishPhasePreparation(phasePreparation, committed);
        phasePreparation = null;
        clock.releasePreparation(sampledServerTick());
    }

    private void cancelInitialNightReservation() {
        if (initialNightReservation == null) return;
        session.host().finishPhasePreparation(initialNightReservation, false);
        initialNightReservation = null;
    }

    private RuntimeException failPhasePreparation(RuntimeException failure) {
        try { finishPhasePreparation(false); }
        catch (RuntimeException cleanup) { if (cleanup != failure) failure.addSuppressed(cleanup); }
        return failure;
    }

    private void tickNightSelection(long tick) {
        if (night.readyToClose(tick)) closeNight();
    }

    private void closeNight() {
        if (!session.actions().allNightPlayersReady()) {
            throw new IllegalStateException("Night closed with unresolved decisions");
        }
        phases.begin(MatchPhase.NIGHT_RESOLUTION, currentTick, 0);
        night.close();
    }

    public void forceCloseNightSelection() {
        if (phase() != MatchPhase.NIGHT_SELECTION) throw new IllegalStateException("Not during night selection");
        int forcedDecisions = session.actions().forceResolveNightDecisions();
        forcedDecisions += session.collectiveNightActions().forceResolveUnresolved();
        closeNight();
        session.audit("admin_force_night_selection", "decisions=" + forcedDecisions);
    }

    public void closeReadyNightForAdministration() {
        session.host().requireOwnerThread();
        if (session.paused()) throw new GameRuleException("MATCH_PAUSED");
        if (phase() != MatchPhase.NIGHT_SELECTION || session.actions().inputsFrozen())
            throw new GameRuleException("NIGHT_CHOICES_LOCKED");
        if (!session.resolution().stable()) throw new GameRuleException("RESOLUTION_UNSETTLED");
        closeNight();
        session.views().publishAll();
    }

    public AdminResult skipPhase(AdminActor actor) {
        var result = new AdminResult[1];
        session.views().mutate(() -> result[0] = skipPhaseInMutation(actor));
        return result[0];
    }

    private AdminResult skipPhaseInMutation(AdminActor actor) {
        session.host().requireOwnerThread();
        java.util.Objects.requireNonNull(actor);
        if (session.paused()) return AdminResult.rejected(AdminResult.Code.LOCKED, "match_paused");
        if (phasePreparationPending()) return new AdminResult(AdminResult.Code.PENDING, true, "phase_preparation_pending");
        if (session.resolution().evaluating()) throw new IllegalStateException("Cannot skip active evaluation");
        if (morning.active()) throw new IllegalStateException("Morning initialization is pending");
        if (session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.DEFERRED
                || session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED) {
            throw new IllegalStateException("Cannot skip unsettled rule resolution");
        }
        switch (phase()) {
            case FREE_DAY -> {
                if (session.prompts().hasPending()) {
                    throw new GameRuleException("GAME.RESOLVE_PROMPTS_BEFORE_SKIPPING");
                }
                session.audit("admin_skip_phase", "FREE_DAY");
                startMeetingPositioning(currentTick, 0);
            }
            case MEETING -> session.meeting().skipPhase();
            case RETURN_HOME -> {
                if (session.prompts().hasPending()) {
                    throw new GameRuleException("GAME.RESOLVE_PROMPTS_BEFORE_SKIPPING");
                }
                session.audit("admin_skip_phase", "RETURN_HOME");
                session.positionController().forceAllIntoPosition();
                movement.lockPlayersInHouses();
                startNight();
            }
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> {
                session.audit("admin_skip_phase", phase().name());
                if (phase() == MatchPhase.NIGHT_SELECTION || session.prompts().hasPending()) {
                    var recovery = session.adminDecisions().forceNightProgress(actor);
                    if (recovery.code() != AdminResult.Code.APPLIED) return recovery;
                }
                while (phase() == MatchPhase.NIGHT_RESOLUTION) {
                    resolveNight();
                    if (!session.resolution().stable() || session.prompts().hasPending())
                        return new AdminResult(AdminResult.Code.PENDING, true, "night_resolution_pending");
                }
                if (phase() == MatchPhase.MORNING) {
                    if (morning.active()) retain(Transition.FREE_DAY, occurrence());
                    else startFreeDay(currentTick);
                }
            }
            default -> throw new GameRuleException("GAME.PHASE_CANNOT_BE_SKIPPED");
        }
        session.views().publishAll();
        return AdminResult.applied("phase_skipped");
    }

    private void resolveNight() {
        if (!night.resolve(currentTick)) return;
        if (session.outcome() != null) {
            beginGameEnd();
            return;
        }
        night.finishResolution();
        advanceRound();
        startMorning();
    }

    private void startMorning() {
        session.choices().openBoundary();
        if (!morning.active()) {
            phases.beginOpenEnded(MatchPhase.MORNING, currentTick);
            morning.start();
        }
        continueMorning();
    }

    private void continueMorning() {
        if (morning.advance(round)) {
            beginGameEnd();
        } else if (!morning.active()) {
            phases.setDeadline(currentTick, session.config().morningTicks());
        }
    }

    private void tickMorning(long tick) {
        if (!phases.expired(tick)) return;
        startFreeDay(tick);
    }

    private void startFreeDay(long tick) {
        var source = occurrence();
        var exit = settleLeavingPhase(source, MatchPhase.FREE_DAY);
        if (exit == ExitSettlement.WAITING) retain(Transition.FREE_DAY, source);
        if (exit != ExitSettlement.READY) return;
        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PhaseStarted(CommittedHistoryBatch.Phase.DAY)));
        phases.begin(MatchPhase.FREE_DAY, tick, session.config().freeDayTicks());
        session.meeting().beginFreeDay();
        movement.beginFreeDay();
        session.views().publishAll();
    }

    private void tickFreeDay(long tick) {
        if (session.meeting().tickFreeDayEarlyEnd(tick)) {
            startMeetingPositioning(tick, phases.remaining(tick), true);
            return;
        }
        if (movement.allPlayersAtMeeting() || phases.expired(tick)) {
            startMeetingPositioning(tick, phases.remaining(tick));
        }
    }

    private void startMeetingPositioning(long tick, long carriedDayTicks) {
        startMeetingPositioning(tick, carriedDayTicks, false);
    }

    private void startMeetingPositioning(long tick, long carriedDayTicks, boolean immediate) {
        if (phase() != MatchPhase.FREE_DAY) {
            throw new IllegalStateException("Meeting positioning can only start during free day");
        }
        var source = occurrence();
        var exit = settleLeavingPhase(source, MatchPhase.MEETING);
        if (exit == ExitSettlement.WAITING) pendingMeeting = new PendingMeeting(source, carriedDayTicks, immediate);
        if (exit != ExitSettlement.READY) return;
        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PhaseStarted(CommittedHistoryBatch.Phase.MEETING)));
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
        session.resetAbilityUses(UseResetPolicy.EACH_MEETING);
        session.meeting().begin(tick, carriedDayTicks, immediate);
        session.resolveEvent(new GameEvent.MeetingStarted(round));
        if (session.phase() != MatchPhase.MEETING) return;
        session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.PHASE, "phase.veiled.meeting", "splash.veiled.meeting.subtitle", "", "phase"));
        session.views().publishAll();
    }

    public void onMeetingFinished() {
        var source = occurrence();
        var exit = settleLeavingPhase(source, MatchPhase.RETURN_HOME);
        if (exit == ExitSettlement.WAITING) retain(Transition.FINISH_MEETING, source);
        if (exit != ExitSettlement.READY) return;
        session.statuses().expire(StatusExpiry.END_OF_DAY);
        session.statuses().expireEndOfDay(round);
        session.committedEffects().expireEndOfDay(round);
        session.resolveEvent(new GameEvent.EveningStarted(round));
        if (!stillOwnsTransition(source)) return;
        if (!session.resolution().stable()) {
            retain(Transition.FINISH_EVENING, source);
            return;
        }
        finishEvening();
    }

    private void finishEvening() {
        if (session.checkWinConditions()) {
            beginGameEnd();
            return;
        }
        startReturnHome();
    }

    private Occurrence occurrence() { return new Occurrence(phase(), phases.transitionRevision()); }

    private boolean stillOwnsTransition(Occurrence source) {
        return phase() == source.phase() && phase() != MatchPhase.GAME_END
            && phases.transitionRevision() == source.revision();
    }

    private void retain(Transition transition, Occurrence source) {
        if (stillOwnsTransition(source)) pending.put(transition, source);
    }

    private boolean resumeTransition(long tick) {
        var requests = pending.entrySet().iterator();
        while (requests.hasNext()) {
            var entry = requests.next();
            var kind = entry.getKey();
            var source = entry.getValue();
            requests.remove();
            if (!stillOwnsTransition(source)) continue;

            switch (kind) {
                case INITIAL_NIGHT -> startNight();
                case FINISH_EVENING -> finishEvening();
                case FINISH_MEETING -> onMeetingFinished();
                case FREE_DAY -> startFreeDay(tick);
            }
            return true;
        }
        var meeting = pendingMeeting;
        pendingMeeting = null;
        if (meeting == null || !stillOwnsTransition(meeting.source())) return false;
        startMeetingPositioning(tick, meeting.carriedDayTicks(), meeting.immediate());
        return true;
    }

    private ExitSettlement settleLeavingPhase(Occurrence source, MatchPhase entering) {
        if (!stillOwnsTransition(source)) return ExitSettlement.ABANDONED;
        session.choices().requestSettlement();
        if (!stillOwnsTransition(source)) return ExitSettlement.ABANDONED;
        session.resolution().pump();
        if (!stillOwnsTransition(source)) return ExitSettlement.ABANDONED;
        boolean matured = session.schedule().endPhase(new net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence(
            round, entering, entering.name(), 0));
        if (!stillOwnsTransition(source)) return ExitSettlement.ABANDONED;
        if (!session.resolution().stable()) return ExitSettlement.WAITING;
        if (matured && (session.outcome() != null || session.checkWinConditions())) {
            beginGameEnd();
            return ExitSettlement.ABANDONED;
        }
        return stillOwnsTransition(source) ? ExitSettlement.READY : ExitSettlement.ABANDONED;
    }

    private void startReturnHome() {
        session.host().beginEvening();
        phases.begin(MatchPhase.RETURN_HOME, currentTick, session.config().returnHomeTicks());
        movement.startReturnHome(currentTick);
    }

    private void tickReturnHome(long tick) {
        if (movement.tickReturnHome(tick)) startNight();
    }

    public void beginGameEnd() {
        beginGameEnd(sampledServerTick());
    }

    public void beginGameEnd(long terminalWorkTick) {
        cancelInitialNightReservation();
        finishPhasePreparation(false);
        leavePauseForGameEnd();
        if (phase() == MatchPhase.GAME_END) {
            advanceTerminalPreparation(terminalWorkTick);
            return;
        }
        if (session.resolution().failure() != null)
            session.audit("terminal_resolution_discarded", session.resolution().failure());
        session.resolution().abandonForGameEnd();
        nightResolver.recordTerminalCancellations();
        session.meeting().closeInterruptedBallot();
        night.recordTerminalCancellations();
        for (var item : session.schedule().pending()) {
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.action.TerminalCancellationRecord(
                item instanceof net.methanium.veiled.game.mechanics.schedule.ScheduledDeath ? "scheduled_death" : "scheduled_observation",
                item.commitmentId(), null, null, null, -1, item.due().round()));
        }
        session.prompts().discardForGameEnd();
        session.execution().discardForGameEnd();
        session.choices().recordTerminalCancellations();
        morning.clear();
        pending.clear();
        pendingMeeting = null;
        session.schedule().clear();
        session.nightDeferrals().clear();
        terminalEntry = new TerminalEntryProgress();
        boolean prepareLive = session.outcome() != null && !session.matchEnd().terminationAdmitted();
        if (prepareLive) {
            phases.beginOpenEnded(MatchPhase.GAME_END, currentTick);
        } else {
            long duration = session.config().gameEndTicks();
            if (session.matchEnd().terminationAdmitted() || duration >= Long.MAX_VALUE - currentTick) duration = 0;
            phases.begin(MatchPhase.GAME_END, currentTick, duration);
        }
        advanceTerminalPreparation(terminalWorkTick);
        if (prepareLive) tickGameEnd(currentTick);
    }

    public void advanceTerminalPreparation(long tick) {
        if (phase() == MatchPhase.GAME_END) terminalEntry.advanceFacts(session);
        nightResolver.cancelFaultedEvaluation();
        session.actionExecutions().advanceTerminal(tick, session.factContext());
        session.resolution().advanceTerminalCleanup(tick);
        finishTerminalPreparation();
    }

    public void prepareTerminalForShutdown(java.util.function.BooleanSupplier mayStart) {
        if (phase() == MatchPhase.GAME_END && !terminalEntry.factsSettled()) {
            if (!mayStart.getAsBoolean()) return;
            terminalEntry.advanceFacts(session);
        }
        while (!session.actionExecutions().terminalPrepared() && mayStart.getAsBoolean())
            session.actionExecutions().finishSlice(session.factContext(), mayStart);
        session.resolution().retryTerminalCleanup(mayStart);
        finishTerminalPreparation();
    }

    public boolean terminalEntryComplete() {
        return phase() == MatchPhase.GAME_END && terminalEntry.factsSettled();
    }

    private void finishTerminalPreparation() {
        if (phase() != MatchPhase.GAME_END || !terminalEntry.factsSettled()) return;
        sealTerminalHistory();
        terminalEntry.accept(TerminalEntryProgress.Step.VIEWS, session.views()::publishAll);
    }

    private void sealTerminalHistory() {
        if (phase() != MatchPhase.GAME_END || !session.actionExecutions().terminalPrepared()
                || !session.resolution().terminalCleanupSettled()) return;

        session.sealRecapHistory();
        if (session.outcome() != null && !session.matchEnd().terminationAdmitted() && !livePreparationStarted) {
            session.presentation().startMatchEndPreparation(session.historySnapshot());
            livePreparationStarted = true;
        }
    }

    private void tickGameEnd(long tick) {
        advanceTerminalPreparation(sampledServerTick());
        if (!session.historySealed()) return;
        if (session.matchEnd().terminationAdmitted()) {
            finished = true;
            return;
        }
        if (session.outcome() != null && session.matchEnd().plan() == null) {
            try {
                var preparation = session.presentation().pollMatchEndPreparation();
                if (preparation instanceof MatchEndPreparation.Pending) return;
                var plan = switch (preparation) {
                    case MatchEndPreparation.Ready ready -> ready.plan();
                    case MatchEndPreparation.Failed failed -> {
                        session.presentation().matchEndPreparationFailed(failed.failure());
                        yield failed.fallback();
                    }
                    case null -> throw new IllegalStateException("Live match result is unavailable");
                    default -> throw new IllegalStateException("Unexpected match-end preparation");
                };
                var timing = session.config().matchEnd();
                var schedule = MatchEndSchedule.create(
                    session.config().gameEndTicks(), timing.resultHoldTicks(), timing.titleLeadTicks(),
                    timing.entryGapTicks(), timing.finalHoldTicks(), plan.entryCount());
                if (schedule.durationTicks() >= Long.MAX_VALUE - tick)
                    throw new IllegalArgumentException("Match-end deadline is not finite");
                session.matchEnd().install(plan, schedule, tick);
                phases.setDeadline(tick, schedule.durationTicks());
            } catch (RuntimeException failure) {
                session.presentation().matchEndPreparationFailed(failure);
                finished = true;
                return;
            }
            session.views().publishAll();
        }
        if (phases.expired(tick)) finished = true;
    }
}
