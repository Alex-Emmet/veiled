package net.methanium.veiled.game.session.lifecycle;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.session.state.*;


import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.lifecycle.PhaseController;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.knowledge.information.delivery.Observation;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;
import net.methanium.veiled.game.session.error.GameRuleException;
import net.methanium.veiled.game.session.ending.MatchEndPreparation;
import net.methanium.veiled.game.session.ending.MatchEndSchedule;

public final class MatchLifecycleController {
    private final GameSession session;
    private final NightResolver nightResolver;
    private final PhaseController phases;
    private long currentTick;
    private int round;
    private boolean finished;
    private boolean initialNightPending;
    private boolean eveningPending;
    private boolean freeDayPending;
    private boolean meetingPending;
    private boolean meetingEndPending;
    private long pendingCarriedDayTicks;
    private boolean pendingImmediateMeeting;
    private final NightLifecycle night;
    private final MorningLifecycle morning;
    private final MatchMovementLifecycle movement;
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

    public void initializeTick(long tick) { currentTick = tick; }
    public void advanceRound() { round++; }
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
            initialNightPending = true;
            return;
        }
        startNight(currentTick);
    }

    public void beginFreeDayForTesting(long tick) {
        initializeTick(tick);
        phases.begin(MatchPhase.FREE_DAY, tick, session.config().freeDayTicks());
        session.meeting().beginFreeDay();
    }

    public void beginMeetingForTesting(long tick) {
        initializeTick(tick);
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
    }

    public void advanceGameEndClock(net.methanium.veiled.game.participant.admin.MatchClock clock, long tick, boolean awaitingActivation) {
        if (awaitingActivation || session.phase() != MatchPhase.GAME_END || session.finished()) return;
        session.initializeClock(tick);
        long matchTick = clock.now();
        clock.resume(tick);
        tick(matchTick);
    }

    public void tick(long tick) {
        currentTick = tick;
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        session.positionController().tick(tick);
        if (session.prompts().tick(tick) && !morning.active()) session.views().publishAll();
        if (session.choices().tick(tick) && !morning.active()) session.views().publishAll();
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
        session.schedule().advanceOccurrence();
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        if (!session.resolution().stable()) return;

        if (initialNightPending) {
            initialNightPending = false;
            startNight(tick);
            return;
        }
        if (eveningPending) {
            eveningPending = false;
            finishEvening();
            return;
        }
        if (meetingEndPending) { meetingEndPending = false; onMeetingFinished(); return; }
        if (freeDayPending) { freeDayPending = false; startFreeDay(tick); return; }
        if (meetingPending) { meetingPending = false; startMeetingPositioning(tick, pendingCarriedDayTicks, pendingImmediateMeeting); return; }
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

    private void startNight(long tick) {
        if (!settleLeavingPhase(MatchPhase.NIGHT_SELECTION)) { initialNightPending = session.outcome() == null; return; }
        phases.beginOpenEnded(MatchPhase.NIGHT_SELECTION, tick);
        night.start(tick);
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

    public void skipPhase() {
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
                startNight(currentTick);
            }
            case NIGHT_SELECTION, NIGHT_RESOLUTION -> {
                session.audit("admin_skip_phase", phase().name());
                recoverPendingPrompts();
                if (phase() == MatchPhase.NIGHT_SELECTION) forceCloseNightSelection();
                while (phase() == MatchPhase.NIGHT_RESOLUTION) {
                    resolveNight();
                    recoverPendingPrompts();
                    if (!session.resolution().stable()) return;
                }
                if (phase() == MatchPhase.MORNING) {
                    if (morning.active()) freeDayPending = true;
                    else startFreeDay(currentTick);
                }
            }
            default -> throw new GameRuleException("GAME.PHASE_CANNOT_BE_SKIPPED");
        }
        session.views().publishAll();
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

    private void recoverPendingPrompts() {
        while (session.prompts().hasPending()) {
            if (session.prompts().forceResolveAccordingToPolicy() == 0) {
                throw new GameRuleException("GAME.PROMPT_RECOVERY_REQUIRES_CHOICE");
            }
        }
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
        if (!settleLeavingPhase(MatchPhase.FREE_DAY)) { freeDayPending = session.outcome() == null; return; }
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
        if (!settleLeavingPhase(MatchPhase.MEETING)) {
            meetingPending = session.outcome() == null;
            pendingCarriedDayTicks = carriedDayTicks;
            pendingImmediateMeeting = immediate;
            return;
        }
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
        if (!settleLeavingPhase(MatchPhase.RETURN_HOME)) { meetingEndPending = session.outcome() == null; return; }
        session.statuses().expire(StatusExpiry.END_OF_DAY);
        session.statuses().expireEndOfDay(round);
        session.committedEffects().expireEndOfDay(round);
        session.resolveEvent(new GameEvent.EveningStarted(round));
        if (!session.resolution().stable()) {
            eveningPending = true;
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

    private boolean settleLeavingPhase(MatchPhase entering) {
        session.choices().requestSettlement();
        session.resolution().pump();
        boolean matured = session.schedule().endPhase(new net.methanium.veiled.game.mechanics.schedule.PhaseOccurrence(
            round, entering, entering.name(), 0));
        if (!session.resolution().stable()) return false;
        if (matured && (session.outcome() != null || session.checkWinConditions())) {
            beginGameEnd();
            return false;
        }
        return true;
    }

    private void startReturnHome() {
        session.host().beginEvening();
        phases.begin(MatchPhase.RETURN_HOME, currentTick, session.config().returnHomeTicks());
        movement.startReturnHome(currentTick);
    }

    private void tickReturnHome(long tick) {
        if (movement.tickReturnHome(tick)) startNight(tick);
    }

    public void beginGameEnd() {
        beginGameEnd(session.sampledServerTick());
    }

    public void beginGameEnd(long terminalWorkTick) {
        session.leavePauseForGameEnd();
        if (phase() == MatchPhase.GAME_END) return;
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
        initialNightPending = false;
        eveningPending = false;
        freeDayPending = false;
        meetingPending = false;
        meetingEndPending = false;
        session.schedule().clear();
        session.nightDeferrals().clear();
        boolean prepareLive = session.outcome() != null && !session.matchEnd().terminationAdmitted();
        if (prepareLive) {
            phases.beginOpenEnded(MatchPhase.GAME_END, currentTick);
        } else {
            long duration = session.config().gameEndTicks();
            if (session.matchEnd().terminationAdmitted() || duration >= Long.MAX_VALUE - currentTick) duration = 0;
            phases.begin(MatchPhase.GAME_END, currentTick, duration);
        }
        session.announceDeaths();
        session.presentation().revealAllLifeStates();
        session.choices().revealConcealedSelections();
        session.positionController().clearLocks();
        advanceTerminalPreparation(terminalWorkTick);
        session.views().publishAll();
        if (prepareLive) tickGameEnd(currentTick);
    }

    public void advanceTerminalPreparation(long tick) {
        nightResolver.cancelFaultedEvaluation();
        session.actionExecutions().advanceTerminal(tick, session.factContext());
        session.resolution().advanceTerminalCleanup(tick);
        sealTerminalHistory();
    }

    public void prepareTerminalForShutdown(java.util.function.BooleanSupplier mayStart) {
        while (!session.actionExecutions().terminalPrepared() && mayStart.getAsBoolean())
            session.actionExecutions().finishSlice(session.factContext(), mayStart);
        session.resolution().retryTerminalCleanup(mayStart);
        sealTerminalHistory();
    }

    private void sealTerminalHistory() {
        if (phase() == MatchPhase.GAME_END && session.actionExecutions().terminalPrepared()
                && session.resolution().terminalCleanupSettled() && !session.historySealed()) {
            session.sealRecapHistory();
            if (session.outcome() != null && !session.matchEnd().terminationAdmitted())
                session.presentation().startMatchEndPreparation(session.historySnapshot());
        }
    }

    private void tickGameEnd(long tick) {
        advanceTerminalPreparation(session.sampledServerTick());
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
