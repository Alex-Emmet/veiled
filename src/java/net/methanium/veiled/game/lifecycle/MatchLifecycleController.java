package net.methanium.veiled.game.lifecycle;

import net.methanium.veiled.game.GameSession;
import net.methanium.veiled.game.MatchPhase;
import net.methanium.veiled.game.TickMath;
import net.methanium.veiled.game.PhaseController;
import net.methanium.veiled.game.ability.UseResetPolicy;
import net.methanium.veiled.game.action.NightResolver;
import net.methanium.veiled.game.event.GameEvent;
import net.methanium.veiled.game.history.NightOpeningSeatsRecord;
import net.methanium.veiled.game.information.Observation;
import net.methanium.veiled.game.player.GamePlayer;
import net.methanium.veiled.game.status.StatusExpiry;
import net.methanium.veiled.map.PositionKind;
import net.methanium.veiled.position.PositionAssignments;
import net.methanium.veiled.position.PositionTiming;
import net.methanium.veiled.server.VeiledOperationException;

public final class MatchLifecycleController {
    private enum MorningStep {
        JOURNAL, WORLD, ABILITIES, ITEMS, SHOP_EVENTS, DELIVERIES, DECLARATIONS,
        LIFE_STATES, OBSERVATIONS, STATUSES, EVENT, PRESENTATION, DEATHS,
        WIN_CHECK, VIEWS, COMPLETE
    }

    private final GameSession session;
    private final NightResolver nightResolver;
    private final PhaseController phases;
    private long currentTick;
    private long nightMinimumEndTick;
    private long returnHomeArrivalDeadline;
    private long returnHomeForceDeadline;
    private int round;
    private boolean finished;
    private boolean initialNightPending;
    private boolean eveningPending;
    private boolean freeDayPending;
    private boolean meetingPending;
    private boolean meetingEndPending;
    private long pendingCarriedDayTicks;
    private boolean pendingImmediateMeeting;
    private MorningStep morningStep;
    private net.methanium.veiled.game.item.MorningItemResult morningItems;
    private boolean morningEventSubmitted;
    private net.methanium.veiled.game.action.NightPreparation nightPreparation;
    public net.methanium.veiled.game.action.NightPreparation nightPreparation() { return nightPreparation; }

    public MatchLifecycleController(GameSession session, NightResolver nightResolver) {
        this.session = session;
        this.nightResolver = nightResolver;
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
        return phase() == MatchPhase.MEETING
            ? session.meeting().remainingTicks(currentTick) : phases.remaining(currentTick);
    }

    public long nightMinimumTicksRemaining() {
        return phase() != MatchPhase.NIGHT_SELECTION ? 0L : Math.max(0L, nightMinimumEndTick - currentTick);
    }

    public net.methanium.veiled.game.admin.AdminResult extendDiscussion(long ticks,
            net.methanium.veiled.game.admin.AdminActor actor) {
        if (!session.resolution().stable()) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.LOCKED, "resolution_unsettled");
        if (ticks <= 0) return net.methanium.veiled.game.admin.AdminResult.rejected(
            net.methanium.veiled.game.admin.AdminResult.Code.INVALID, "invalid_duration");
        long before = phaseTicksRemaining();
        try {
            if (phase() == MatchPhase.FREE_DAY) phases.extendDeadline(ticks);
            else if (phase() == MatchPhase.MEETING && session.meeting().state()
                    == net.methanium.veiled.game.meeting.MeetingState.DISCUSSION) session.meeting().extendDiscussion(ticks);
            else return net.methanium.veiled.game.admin.AdminResult.rejected(
                net.methanium.veiled.game.admin.AdminResult.Code.UNAVAILABLE, "unsupported_timer");
        } catch (ArithmeticException | IllegalArgumentException invalid) {
            return net.methanium.veiled.game.admin.AdminResult.rejected(
                net.methanium.veiled.game.admin.AdminResult.Code.INVALID, "invalid_duration");
        }
        session.audit("admin_time_add", actor + ":" + before + ":" + phaseTicksRemaining());
        session.views().publishAll();
        return net.methanium.veiled.game.admin.AdminResult.applied("discussion_extended");
    }

    public void initializeTick(long tick) { currentTick = tick; }
    public void advanceRound() { round++; }
    public void queueMorningObservation(Observation observation) { session.schedule().observe(observation); }
    public void clearTransientState() {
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

    public void tick(long tick) {
        currentTick = tick;
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        session.positionController().tick(tick);
        if (session.prompts().tick(tick) && morningStep == null) session.views().publishAll();
        session.resolution().pumpForTick(tick);
        nightResolver.resumePendingEvaluation(tick);
        if (phase() == MatchPhase.GAME_END) {
            tickGameEnd(tick);
            return;
        }
        if (morningStep != null
                && session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED)
            throw new IllegalStateException("Morning rule resolution failed");
        if (!session.resolution().stable()) return;
        if (morningStep != null) {
            continueMorning();
            return;
        }
        session.schedule().occurrence();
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
        if (!settleLeavingPhase()) { initialNightPending = session.outcome() == null; return; }
        phases.beginOpenEnded(MatchPhase.NIGHT_SELECTION, tick);
        session.photography().onNightStarted(tick);
        session.ledger().causalFact(session.factContext(), new NightOpeningSeatsRecord(
            session.round(), session.playersBySeat().stream().filter(GamePlayer::alive)
                .map(GamePlayer::id).toList()));
        session.presentation().splashAll("splash.veiled.night.title", "splash.veiled.night.subtitle", "",
            net.methanium.veiled.network.notice.UiNoticePriority.PHASE, "phase");
        session.journal().beginNight();
        session.resetAbilityUses(UseResetPolicy.EACH_NIGHT);
        session.actions().beginNight();
        nightResolver.reset();
        nightPreparation = null;
        session.collectiveNightActions().beginNight();
        session.host().freezeAtMidnight();
        session.grimoire().captureNightOpportunities();
        nightMinimumEndTick = TickMath.deadline(tick, session.config().nightMinimumTicks());
        if (round == 0) {
            session.applyAbilityResolutions(session.events().dispatchAutomatic(
                new GameEvent.NightStep(round, net.methanium.veiled.game.ability.ResolutionStep.INFORMATION),
                ability -> ability.definition().id().equals("spy_grimoire")));
        }
        session.views().publishAll();
    }

    private void tickNightSelection(long tick) {
        session.actions().tickAutoPass();
        if (tick < nightMinimumEndTick) return;
        if (!session.actions().allNightPlayersReady()) return;
        closeNight();
    }

    private void closeNight() {
        if (!session.actions().allNightPlayersReady()) {
            throw new IllegalStateException("Night closed with unresolved decisions");
        }
        phases.begin(MatchPhase.NIGHT_RESOLUTION, currentTick, 0);
        nightPreparation = new net.methanium.veiled.game.action.NightPreparation(session, nightResolver);
        nightPreparation.advance();
        session.views().publishAll();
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
        if (morningStep != null) throw new IllegalStateException("Morning initialization is pending");
        if (session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.DEFERRED
                || session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED) {
            throw new IllegalStateException("Cannot skip unsettled rule resolution");
        }
        switch (phase()) {
            case FREE_DAY -> {
                if (session.prompts().hasPending()) {
                    throw VeiledOperationException.translated("error.veiled.game.resolve_prompts_before_skipping");
                }
                session.audit("admin_skip_phase", "FREE_DAY");
                startMeetingPositioning(currentTick, 0);
            }
            case MEETING -> session.meeting().skipPhase();
            case RETURN_HOME -> {
                if (session.prompts().hasPending()) {
                    throw VeiledOperationException.translated("error.veiled.game.resolve_prompts_before_skipping");
                }
                session.audit("admin_skip_phase", "RETURN_HOME");
                session.positionController().forceAllIntoPosition();
                lockPlayersInHouses();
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
                if (phase() == MatchPhase.MORNING) startFreeDay(currentTick);
            }
            default -> throw VeiledOperationException.translated("error.veiled.game.phase_cannot_be_skipped");
        }
        session.views().publishAll();
    }

    private void resolveNight() {
        if (nightPreparation == null) throw new IllegalStateException("Missing night preparation");
        nightPreparation.advance();
        if (phase() == MatchPhase.GAME_END || !nightPreparation.resolverStarted()) return;
        nightResolver.tick(currentTick);
        if (!nightResolver.complete() || !session.resolution().stable()) return;
        if (session.outcome() != null) {
            beginGameEnd();
            return;
        }
        session.journal().nightResolutionFacts(session.ledger(), session.round());
        nightResolver.reset();
        advanceRound();
        startMorning();
    }

    private void recoverPendingPrompts() {
        while (session.prompts().hasPending()) {
            if (session.prompts().forceResolveAccordingToPolicy() == 0) {
                throw VeiledOperationException.translated("error.veiled.game.prompt_recovery_requires_choice");
            }
        }
    }

    private void startMorning() {
        session.choices().openBoundary();
        if (morningStep != null) {
            continueMorning();
            return;
        }
        phases.beginOpenEnded(MatchPhase.MORNING, currentTick);
        morningStep = MorningStep.JOURNAL;
        morningEventSubmitted = false;
        continueMorning();
    }

    private void continueMorning() {
        while (morningStep != null) {
            switch (morningStep) {
                case JOURNAL -> {
                    session.journal().beginMorning();
                    morningStep = MorningStep.WORLD;
                }
                case WORLD -> {
                    session.host().beginMorning();
                    morningStep = MorningStep.ABILITIES;
                }
                case ABILITIES -> {
                    session.selectedRoles().expireGrants();
                    session.resetAbilityUses(UseResetPolicy.EACH_DAY);
                    morningStep = MorningStep.ITEMS;
                }
                case ITEMS -> {
                    morningItems = session.beginMorningItems(round);
                    morningStep = MorningStep.SHOP_EVENTS;
                }
                case SHOP_EVENTS -> {
                    session.host().publishShopEvents(session);
                    morningStep = MorningStep.DELIVERIES;
                }
                case DELIVERIES -> {
                    session.host().deliverMatchItems(session, morningItems.deliveries());
                    morningStep = MorningStep.DECLARATIONS;
                }
                case DECLARATIONS -> {
                    net.methanium.veiled.game.core.CoreProposedCommitments.announceMorning(session);
                    morningStep = MorningStep.LIFE_STATES;
                }
                case LIFE_STATES -> {
                    session.presentation().revealAllLifeStates();
                    morningStep = MorningStep.OBSERVATIONS;
                }
                case OBSERVATIONS -> {
                    session.schedule().deliverMorning(round);
                    morningStep = MorningStep.STATUSES;
                }
                case STATUSES -> {
                    session.statuses().expire(StatusExpiry.START_OF_MORNING);
                    session.statuses().advanceRound();
                    morningStep = MorningStep.EVENT;
                }
                case EVENT -> {
                    if (session.resolution().status() == net.methanium.veiled.game.resolution.ResolutionStatus.FAILED)
                        throw new IllegalStateException("Morning rule resolution failed");
                    if (!morningEventSubmitted) {
                        morningEventSubmitted = true;
                        session.resolveEvent(new GameEvent.MorningStarted(round));
                    }
                    if (!session.resolution().stable()) return;
                    morningStep = MorningStep.PRESENTATION;
                }
                case PRESENTATION -> {
                    session.presentation().splashAll("time.veiled.day", "splash.veiled.day.subtitle", Integer.toString(round),
                        net.methanium.veiled.network.notice.UiNoticePriority.PHASE, "phase");
                    morningStep = MorningStep.DEATHS;
                }
                case DEATHS -> {
                    session.journal().morningDeaths(round, session.ledger().deathsTonight(round - 1));
                    session.announceDeaths();
                    morningStep = MorningStep.WIN_CHECK;
                }
                case WIN_CHECK -> {
                    if (session.checkWinConditions()) {
                        morningStep = null;
                        morningItems = null;
                        beginGameEnd();
                        return;
                    }
                    morningStep = MorningStep.VIEWS;
                }
                case VIEWS -> {
                    session.views().publishAll();
                    morningStep = MorningStep.COMPLETE;
                }
                case COMPLETE -> {
                    phases.setDeadline(currentTick, session.config().morningTicks());
                    morningItems = null;
                    morningStep = null;
                    return;
                }
            }
        }
    }

    private void tickMorning(long tick) {
        if (!phases.expired(tick)) return;
        startFreeDay(tick);
    }

    private void startFreeDay(long tick) {
        if (!settleLeavingPhase()) { freeDayPending = session.outcome() == null; return; }
        session.journal().beginDay();
        phases.begin(MatchPhase.FREE_DAY, tick, session.config().freeDayTicks());
        session.meeting().beginFreeDay();
        for (GamePlayer player : session.players()) {
            session.positionController().assign(player.id(),
                PositionAssignments.free(PositionKind.FREE, session.map().daySpawn()));
        }
        session.positionController().clearLocks();
        session.views().publishAll();
    }

    private void tickFreeDay(long tick) {
        if (session.meeting().tickFreeDayEarlyEnd(tick)) {
            startMeetingPositioning(tick, phases.remaining(tick), true);
            return;
        }
        if (session.positionController().allConnectedPlayersInsideTargets(
                session.players(), player -> session.slot(player).meetingSeat()) || phases.expired(tick)) {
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
        if (!settleLeavingPhase()) {
            meetingPending = session.outcome() == null;
            pendingCarriedDayTicks = carriedDayTicks;
            pendingImmediateMeeting = immediate;
            return;
        }
        session.journal().beginMeeting();
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
        session.resetAbilityUses(UseResetPolicy.EACH_MEETING);
        session.meeting().begin(tick, carriedDayTicks, immediate);
        session.resolveEvent(new GameEvent.MeetingStarted(round));
        if (session.phase() != MatchPhase.MEETING) return;
        session.presentation().splashAll("phase.veiled.meeting", "splash.veiled.meeting.subtitle", "",
            net.methanium.veiled.network.notice.UiNoticePriority.PHASE, "phase");
        session.views().publishAll();
    }

    public void onMeetingFinished() {
        if (!settleLeavingPhase()) { meetingEndPending = session.outcome() == null; return; }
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

    private boolean settleLeavingPhase() {
        session.choices().requestSettlement();
        session.resolution().pump();
        boolean matured = session.schedule().endPhase();
        if (!session.resolution().stable()) return false;
        if (matured && (session.outcome() != null || session.checkWinConditions())) {
            beginGameEnd();
            return false;
        }
        return true;
    }

    private void startReturnHome() {
        long tick = currentTick;
        session.host().beginEvening();
        phases.begin(MatchPhase.RETURN_HOME, tick, session.config().returnHomeTicks());
        returnHomeArrivalDeadline = TickMath.deadline(tick, session.config().returnHomeTicks());
        returnHomeForceDeadline = returnHomeArrivalDeadline;
        PositionTiming timing = new PositionTiming(session.config().returnHomeTicks());
        for (GamePlayer player : session.players()) {
            session.positionController().assignAndTransition(player.id(),
                PositionAssignments.free(PositionKind.HOUSE, session.slot(player).house()), tick, timing);
        }
        session.views().publishAll();
    }

    private void tickReturnHome(long tick) {
        boolean changed = false;
        for (GamePlayer player : session.players()) {
            if (session.home(player.id())) continue;
            var room = session.runtimePositions().houseRoom(player.seatIndex());
            if (!session.positionController().inside(player.id(), new net.methanium.veiled.position.PositionConstraint.Room(room))) continue;
            session.positionController().assign(player.id(), PositionAssignments.hardRoom(
                PositionKind.HOUSE, session.slot(player).house(), room));
            changed = true;
        }
        if (changed) session.views().publishAll();
        if (session.players().stream().filter(GamePlayer::connected).allMatch(player -> session.home(player.id()))
                && session.players().stream().anyMatch(GamePlayer::connected)) {
            lockPlayersInHouses();
            startNight(tick);
        } else if (tick >= returnHomeForceDeadline) {
            session.positionController().forceAllIntoPosition();
            lockPlayersInHouses();
            startNight(tick);
        }
    }

    private void lockPlayersInHouses() {
        for (GamePlayer player : session.players()) {
            session.positionController().assign(player.id(), PositionAssignments.hardRoom(
                PositionKind.HOUSE, session.slot(player).house(), session.runtimePositions().houseRoom(player.seatIndex())));
        }
    }

    public void beginGameEnd() {
        session.leavePauseForGameEnd();
        if (phase() == MatchPhase.GAME_END) return;
        if (session.resolution().failure() != null)
            session.audit("terminal_resolution_discarded", session.resolution().failure());
        nightResolver.recordTerminalCancellations();
        session.meeting().closeInterruptedBallot();
        if (nightPreparation != null && !nightPreparation.resolverStarted()) {
            for (int i = 0; i < nightPreparation.commitmentCursor(); i++)
                nightResolver.recordUnexecuted(nightPreparation.admitted().get(i),
                    net.methanium.veiled.game.history.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
        }
        for (var item : session.schedule().pending()) {
            session.ledger().causalFact(session.factContext(), new net.methanium.veiled.game.history.TerminalCancellationRecord(
                item instanceof net.methanium.veiled.game.schedule.ScheduledDeath ? "scheduled_death" : "scheduled_observation",
                item.commitmentId(), null, null, null, -1, item.due().round()));
        }
        session.prompts().discardForGameEnd();
        session.execution().discardForGameEnd();
        session.resolution().abandonForGameEnd();
        morningStep = null;
        morningItems = null;
        initialNightPending = false;
        eveningPending = false;
        freeDayPending = false;
        meetingPending = false;
        meetingEndPending = false;
        session.schedule().clear();
        session.nightDeferrals().clear();
        phases.begin(MatchPhase.GAME_END, currentTick, session.config().gameEndTicks());
        session.announceDeaths();
        session.presentation().revealAllLifeStates();
        session.positionController().clearLocks();
        session.sealRecapHistory();
        session.views().publishAll();
    }

    private void tickGameEnd(long tick) {
        if (phases.expired(tick)) finished = true;
    }
}
