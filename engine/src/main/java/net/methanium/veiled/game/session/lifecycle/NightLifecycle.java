package net.methanium.veiled.game.session.lifecycle;

import java.util.List;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;
import net.methanium.veiled.game.mechanics.action.resolution.AbilityResolution;

import net.methanium.veiled.game.session.random.*;
import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.session.state.MatchPhase;
import net.methanium.veiled.game.session.random.TickMath;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.action.night.NightPreparation;
import net.methanium.veiled.game.mechanics.action.resolution.NightResolver;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.history.role.NightOpeningSeatsRecord;
import net.methanium.veiled.game.participant.player.GamePlayer;

final class NightLifecycle {
    private final GameSession session;
    private final NightResolver nightResolver;
    private NightPreparation preparation;
    private long nightMinimumEndTick;

    NightLifecycle(GameSession session, NightResolver nightResolver) {
        this.session = session;
        this.nightResolver = nightResolver;
    }

    NightPreparation preparation() { return preparation; }
    long minimumTicksRemaining(long tick) { return Math.max(0L, nightMinimumEndTick - tick); }

    void start(long tick) {
        session.photography().openDevelopmentWindow(tick);
        session.ledger().causalFact(session.factContext(), new NightOpeningSeatsRecord(
            session.round(), session.playersBySeat().stream().filter(GamePlayer::alive)
                .map(GamePlayer::id).toList()));
        session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.PHASE, "splash.veiled.night.title", "splash.veiled.night.subtitle", "", "phase"));
        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PhaseStarted(CommittedHistoryBatch.Phase.NIGHT)));
        session.resetAbilityUses(UseResetPolicy.EACH_NIGHT);
        session.actions().beginNight();
        nightResolver.reset();
        preparation = null;
        session.collectiveNightActions().beginNight();
        session.host().freezeAtMidnight();
        nightMinimumEndTick = TickMath.deadline(tick, session.config().nightMinimumTicks());
        int openingRound = session.round();
        var opportunities = session.grimoire().beginCaptureNightOpportunities();
        // The empty batch is the preparation barrier; its commit records opportunities before Spy can evaluate.
        session.resolution().enqueueChoiceEvaluation(opportunities.map(ignored -> List.<AbilityResolution>of()), () -> {
            for (var opportunity : opportunities.completedValue()) {
                session.ledger().grimoireOpportunity(session.factContext(), opportunity);
            }
            for (var contribution : session.content().lifecycle().nightOpening()) {
                if (!contribution.eligibleRound().test(openingRound)) continue;
                session.resolution().enqueueAutomaticEvaluation(List.of(new GameEvent.NightStep(openingRound,
                        net.methanium.veiled.game.mechanics.ability.policy.ResolutionStep.INFORMATION)),
                    contribution.abilityFilter());
            }
        });
        session.resolution().pump();
        session.views().publishAll();
    }

    boolean readyToClose(long tick) {
        session.actions().tickAutoPass();
        if (tick < nightMinimumEndTick) return false;
        return session.actions().allNightPlayersReady();
    }

    void close() {
        preparation = session.actions().prepareNight(nightResolver);
        preparation.advance();
        session.views().publishAll();
    }

    boolean resolve(long tick) {
        if (preparation == null) throw new IllegalStateException("Missing night preparation");
        preparation.advance();
        if (session.phase() == MatchPhase.GAME_END || !preparation.resolverStarted()) return false;
        nightResolver.tick(tick);
        return nightResolver.complete() && session.resolution().stable();
    }

    void finishResolution() {
        session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.NightFacts(session.ledger().statusApplicationsTonight(session.round()),
            session.ledger().protectionsTonight(session.round()), session.ledger().lethalAttemptsTonight(session.round()))));
        nightResolver.reset();
    }

    void recordTerminalCancellations() {
        if (preparation != null && !preparation.resolverStarted()) {
            for (int i = 0; i < preparation.commitmentCursor(); i++)
                nightResolver.recordUnexecuted(preparation.admitted().get(i),
                    net.methanium.veiled.game.history.action.ActionResolutionStatus.CANCELLED_AT_MATCH_END);
        }
    }
}
