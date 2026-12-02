package net.methanium.veiled.game.session.lifecycle;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;

import net.methanium.veiled.game.items.item.model.*;

import net.methanium.veiled.game.session.state.*;

import net.methanium.veiled.game.session.state.GameSession;
import net.methanium.veiled.game.mechanics.ability.policy.UseResetPolicy;
import net.methanium.veiled.game.mechanics.event.GameEvent;
import net.methanium.veiled.game.mechanics.status.StatusExpiry;

final class MorningLifecycle {
    private enum MorningStep {
        JOURNAL, WORLD, ABILITIES, ITEMS, SHOP_EVENTS, DELIVERIES, DECLARATIONS,
        LIFE_STATES, OBSERVATIONS, STATUSES, EVENT, PRESENTATION, DEATHS,
        WIN_CHECK, VIEWS, COMPLETE
    }

    private final GameSession session;
    private MorningStep morningStep;
    private net.methanium.veiled.game.items.item.model.MorningItemResult morningItems;
    private boolean morningEventSubmitted;

    MorningLifecycle(GameSession session) { this.session = session; }
    boolean active() { return morningStep != null; }
    void start() { morningStep = MorningStep.JOURNAL; morningEventSubmitted = false; }
    void clear() { morningStep = null; morningItems = null; }

    boolean advance(int round) {
        while (morningStep != null) {
            switch (morningStep) {
                case JOURNAL -> {
                    session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.PhaseStarted(CommittedHistoryBatch.Phase.MORNING)));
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
                    if (morningItems == null) return false;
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
                    net.methanium.veiled.game.content.core.roles.state.HarbingerCommitments.announceMorning(session);
                    morningStep = MorningStep.LIFE_STATES;
                }
                case LIFE_STATES -> {
                    session.presentation().revealAllLifeStates();
                    session.choices().revealConcealedSelections();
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
                    if (session.resolution().status() == net.methanium.veiled.game.mechanics.resolution.ResolutionStatus.FAILED)
                        throw new IllegalStateException("Morning rule resolution failed");
                    if (!morningEventSubmitted) {
                        morningEventSubmitted = true;
                        session.resolveEvent(new GameEvent.MorningStarted(round));
                    }
                    if (!session.resolution().stable()) return false;
                    morningStep = MorningStep.PRESENTATION;
                }
                case PRESENTATION -> {
                    session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.PHASE, "time.veiled.day", "splash.veiled.day.subtitle", Integer.toString(round), "phase"));
                    morningStep = MorningStep.DEATHS;
                }
                case DEATHS -> {
                    session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.MorningDeaths(round, session.ledger().deathsTonight(round - 1))));
                    session.announceDeaths();
                    morningStep = MorningStep.WIN_CHECK;
                }
                case WIN_CHECK -> {
                    if (session.checkWinConditions()) {
                        morningStep = null;
                        morningItems = null;
                        return true;
                    }
                    morningStep = MorningStep.VIEWS;
                }
                case VIEWS -> {
                    session.views().publishAll();
                    morningStep = MorningStep.COMPLETE;
                }
                case COMPLETE -> {
                    morningItems = null;
                    morningStep = null;
                    return false;
                }
            }
        }
        return false;
    }

}
