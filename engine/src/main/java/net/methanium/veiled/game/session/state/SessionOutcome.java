package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;


import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.evidence.*;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.stream.Collectors;

import net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement;
import net.methanium.veiled.game.session.contract.MatchNotice;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.resolution.SegmentedList;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;

final class SessionOutcome {
    private final GameSession session;
    private final WinConditionEvaluator winConditions;
    WinConditionEvaluator winConditions() { return winConditions; }
    private GameOutcome outcome;
    private net.methanium.veiled.game.mechanics.win.model.WinDecision committedDecision;
    private final net.methanium.veiled.game.mechanics.win.evidence.WinTraceRecorder winTrace = new net.methanium.veiled.game.mechanics.win.evidence.WinTraceRecorder();
    private final net.methanium.veiled.game.mechanics.win.evidence.ResultContextRecorder resultContext = new net.methanium.veiled.game.mechanics.win.evidence.ResultContextRecorder();
    private final Map<UUID, DeathRecord> pendingDeaths = new HashMap<>();
    private final Map<UUID, DeathEventId> pendingPrivateNotices = new HashMap<>();
    private final SegmentedList.Builder<PublicDeathAnnouncement> publicDeathAnnouncements = new SegmentedList.Builder<>();
    private PendingPublicReveal pendingReveal;

    private record PendingPublicReveal(PublicDeathAnnouncement announcement, List<DeathRecord> deaths) {}

    List<PublicDeathAnnouncement> publicDeathAnnouncements() {
        return publicDeathAnnouncements.snapshot();
    }

    SessionOutcome(GameSession session) {
        this.session = session;
        winConditions = new WinConditionEvaluator(session);
    }

    boolean checkWinConditions() {
        if (outcome != null) return true;
        if (session.phase() == MatchPhase.GAME_END) return false;
        if (!session.resolution().stable()) return false;
        if (session.choices().holdsOutcome()) return false;
        var evaluation = winConditions.evaluateDetailed(java.util.Set.of());
        resultContext.record(session, evaluation);
        winTrace.recordChangedEvaluation(session, evaluation);
        var result = evaluation.decision();

        if (result.isPresent()) {
            committedDecision = result.get();
            outcome = committedDecision.outcome();
            net.methanium.veiled.game.mechanics.win.evidence.VictoryEvidenceRecorder.record(session, committedDecision);
            long evaluatedAfter = session.ledger().latestFactId();
            List<net.methanium.veiled.game.history.role.PlayerFinalState> finalPlayers = session.playersBySeat().stream()
                .map(player -> {
                    var role = player.role().definition();
                    return new net.methanium.veiled.game.history.role.PlayerFinalState(player.id(), player.alive(),
                        new net.methanium.veiled.game.history.role.RoleSnapshot(role.id(), player.effectiveTeam(), role.archetype()));
                }).toList();
            session.ledger().outcome(session.factContext(), new net.methanium.veiled.game.history.outcome.MatchOutcomeRecord(
                outcome, evaluatedAfter, finalPlayers));
            if (session.journal() != null) session.journal().committed(CommittedHistoryBatch.single(new CommittedHistoryBatch.GameEnded(outcome)));
            session.audit("game_outcome", outcome.winningTeam() + ":" + outcome.ruleId());
            return true;
        }

        return false;
    }

    GameOutcome outcome() {
        return outcome;
    }

    net.methanium.veiled.game.mechanics.win.model.WinDecision committedDecision() { return committedDecision; }

    void onDeathsFinalized(List<DeathRecord> deaths) {
        boolean publicNow = !concealLifeChanges();
        for (DeathRecord death : deaths) {
            var event = Objects.requireNonNull(death.eventId());
            pendingDeaths.put(death.victim(), death);
            if (!publicNow) pendingPrivateNotices.put(death.victim(), event);
            if (publicNow) session.presentation().revealLifeState(death.victim());
        }
        if (publicNow && !deaths.isEmpty()) session.views().publishAll();
    }

    void discloseDeathToOwner(UUID owner, DeathEventId death) {
        if (!session.player(owner).connected() || !death.equals(pendingPrivateNotices.get(owner))) return;
        session.presentation().notice(owner, new MatchNotice(MatchNotice.Kind.LIFE_EVENT,
            "splash.veiled.death.title", "splash.veiled.death.subtitle", "", "life"));
        pendingPrivateNotices.remove(owner, death);
    }

    void announceDeaths() {
        do {
            if (pendingReveal == null) {
                var deaths = session.playersBySeat().stream()
                    .filter(player -> !player.alive())
                    .map(player -> pendingDeaths.get(player.id()))
                    .filter(Objects::nonNull)
                    .toList();
                if (deaths.isEmpty()) return;

                var players = deaths.stream().map(DeathRecord::victim).toList();
                var announcement = new PublicDeathAnnouncement(publicDeathAnnouncements.size(), session.round(), players,
                    players.size() == 1 ? "splash.veiled.public_death.single" : "splash.veiled.public_death.multiple",
                    players.stream().map(session::playerName).collect(Collectors.joining(", ")));
                pendingReveal = new PendingPublicReveal(announcement, deaths);
                publicDeathAnnouncements.add(announcement);
            }

            for (var death : pendingReveal.deaths()) {
                publishDeathNotice(() -> discloseDeathToOwner(death.victim(), death.eventId()));
            }
            var announcement = pendingReveal.announcement();
            publishDeathNotice(() -> session.presentation().noticeAll(new MatchNotice(MatchNotice.Kind.LIFE_EVENT,
                announcement.titleTranslationKey(), "", announcement.argument(), "life")));
            for (var death : pendingReveal.deaths()) {
                pendingDeaths.remove(death.victim(), death);
                pendingPrivateNotices.remove(death.victim(), death.eventId());
            }
            pendingReveal = null;
        } while (!pendingDeaths.isEmpty());
    }

    private void publishDeathNotice(Runnable notice) {
        if (session.phase() != MatchPhase.GAME_END) {
            notice.run();
            return;
        }

        try {
            notice.run();
        } catch (RuntimeException deliveryFailure) {
            System.getLogger(SessionOutcome.class.getName()).log(System.Logger.Level.WARNING,
                "Could not publish terminal death notice", deliveryFailure);
        }
    }

    void announcePublicDeaths() {
        if (!concealLifeChanges()) announceDeaths();
    }

    private boolean concealLifeChanges() {
        return switch (session.phase()) {
            case RETURN_HOME, NIGHT_SELECTION, NIGHT_RESOLUTION -> true;
            default -> false;
        };
    }

    void onPlayerRevived(UUID playerId) {
        pendingDeaths.remove(playerId);
        pendingPrivateNotices.remove(playerId);
        if (concealLifeChanges()) return;
        session.presentation().revealLifeState(playerId);
        session.views().publishAll();
    }

}
