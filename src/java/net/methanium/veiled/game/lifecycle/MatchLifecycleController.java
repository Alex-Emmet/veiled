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

    public MatchLifecycleController(GameSession session, NightResolver nightResolver) {
        this.session = session;
        this.nightResolver = nightResolver;
        this.phases = new PhaseController((previous, next, tick) -> session.audit("phase", previous + "->" + next));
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

    public void initializeTick(long tick) { currentTick = tick; }
    public void advanceRound() { round++; }
    public void queueMorningObservation(Observation observation) { session.schedule().observe(observation); }
    public void clearTransientState() {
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
    }

    public void beginMeetingForTesting(long tick) {
        initializeTick(tick);
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
    }

    public void tick(long tick) {
        currentTick = tick;
        session.positionController().tick(tick);
        if (session.prompts().tick(tick)) session.views().publishAll();
        session.resolution().pumpForTick(tick);
        if (!session.resolution().stable()) return;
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
        if (meetingPending) { meetingPending = false; startMeetingPositioning(tick, pendingCarriedDayTicks); return; }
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
        session.collectiveNightActions().beginNight();
        session.host().freezeAtMidnight();
        session.grimoire().captureNightOpportunities();
        nightMinimumEndTick = TickMath.deadline(tick, session.config().nightMinimumTicks());
        session.views().publishAll();
    }

    private void tickNightSelection(long tick) {
        session.actions().tickAutoPass();
        if (tick < nightMinimumEndTick) return;
        if (!session.actions().allNightDecisionsResolved()) return;
        closeNight();
    }

    private void closeNight() {
        if (!session.actions().allNightDecisionsResolved()) {
            throw new IllegalStateException("Night closed with unresolved decisions");
        }
        session.collectiveNightActions().lock();
        phases.begin(MatchPhase.NIGHT_RESOLUTION, currentTick, 0);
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
        if (!nightResolver.started()) nightResolver.begin(session.actions().lockAllAndSnapshot());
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
        session.journal().beginMorning();
        session.journal().morningDeaths(session.ledger().deathsTonight(round - 1));
        session.host().beginMorning();
        session.resetAbilityUses(UseResetPolicy.EACH_DAY);
        phases.begin(MatchPhase.MORNING, currentTick, session.config().morningTicks());
        var itemResult = session.beginMorningItems(round);
        session.host().publishShopEvents(session);
        session.host().deliverMatchItems(session, itemResult.deliveries());
        net.methanium.veiled.game.core.CoreProposedCommitments.announceMorning(session);
        session.presentation().revealAllLifeStates();
        session.schedule().deliverMorning(round);
        session.statuses().expire(StatusExpiry.START_OF_MORNING);
        session.statuses().advanceRound();
        session.resolveEvent(new GameEvent.MorningStarted(round));
        session.presentation().splashAll("time.veiled.day", "splash.veiled.day.subtitle", Integer.toString(round),
            net.methanium.veiled.network.notice.UiNoticePriority.PHASE, "phase");
        session.announceDeaths();
        if (session.checkWinConditions()) beginGameEnd();
        session.views().publishAll();
    }

    private void tickMorning(long tick) {
        if (!phases.expired(tick)) return;
        startFreeDay(tick);
    }

    private void startFreeDay(long tick) {
        if (!settleLeavingPhase()) { freeDayPending = session.outcome() == null; return; }
        session.journal().beginDay();
        phases.begin(MatchPhase.FREE_DAY, tick, session.config().freeDayTicks());
        for (GamePlayer player : session.players()) {
            session.positionController().assign(player.id(),
                PositionAssignments.free(PositionKind.FREE, session.map().daySpawn()));
        }
        session.positionController().clearLocks();
        session.views().publishAll();
    }

    private void tickFreeDay(long tick) {
        if (session.positionController().allConnectedPlayersInsideTargets(
                session.players(), player -> session.slot(player).meetingSeat()) || phases.expired(tick)) {
            startMeetingPositioning(tick, phases.remaining(tick));
        }
    }

    private void startMeetingPositioning(long tick, long carriedDayTicks) {
        if (phase() != MatchPhase.FREE_DAY) {
            throw new IllegalStateException("Meeting positioning can only start during free day");
        }
        if (!settleLeavingPhase()) {
            meetingPending = session.outcome() == null;
            pendingCarriedDayTicks = carriedDayTicks;
            return;
        }
        session.journal().beginMeeting();
        phases.beginOpenEnded(MatchPhase.MEETING, tick);
        session.resetAbilityUses(UseResetPolicy.EACH_MEETING);
        session.meeting().begin(tick, carriedDayTicks);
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
        if (session.positionController().allConnectedPlayersInside(session.players())) {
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
        session.resolution().cancelPendingResolutions();
        session.schedule().clear();
        session.nightDeferrals().clear();
        session.announceDeaths();
        session.presentation().revealAllLifeStates();
        phases.begin(MatchPhase.GAME_END, currentTick, session.config().gameEndTicks());
        session.positionController().clearLocks();
        session.views().publishAll();
    }

    private void tickGameEnd(long tick) {
        if (phases.expired(tick)) finished = true;
    }
}
