package net.methanium.veiled.game.session.state;

import net.methanium.veiled.game.history.output.CommittedHistoryBatch;


import net.methanium.veiled.game.mechanics.death.model.*;
import net.methanium.veiled.game.mechanics.win.evidence.*;
import net.methanium.veiled.game.mechanics.win.model.*;
import net.methanium.veiled.game.mechanics.win.rules.*;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.mechanics.death.model.DeathRecord;
import net.methanium.veiled.game.mechanics.action.effect.knowledge.PublicNoticeEffect;
import net.methanium.veiled.game.knowledge.presentation.PublicDeclaration;
import net.methanium.veiled.game.mechanics.win.rules.WinConditionEvaluator;

final class SessionOutcome {
    private final GameSession session;
    private final WinConditionEvaluator winConditions;
    WinConditionEvaluator winConditions() { return winConditions; }
    private GameOutcome outcome;
    private net.methanium.veiled.game.mechanics.win.model.WinDecision committedDecision;
    private final net.methanium.veiled.game.mechanics.win.evidence.WinTraceRecorder winTrace = new net.methanium.veiled.game.mechanics.win.evidence.WinTraceRecorder();
    private final net.methanium.veiled.game.mechanics.win.evidence.ResultContextRecorder resultContext = new net.methanium.veiled.game.mechanics.win.evidence.ResultContextRecorder();
    // Keep chained deaths together, and conceal night deaths until the public reveal.
    private final java.util.Set<UUID> pendingDeathAnnouncements = new java.util.HashSet<>();
    // Private night death screens must also wait for required death choices to resolve.
    private final java.util.Set<UUID> pendingPrivateDeathAnnouncements = new java.util.HashSet<>();
    // Without a presentation acknowledgement, retain every public announcement in the summary.
    private final List<net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement> publicDeathAnnouncements = new java.util.ArrayList<>();
    private final List<PublicDeclaration> publicDeclarations = new java.util.ArrayList<>();

    void recordPublicDeclaration(PublicNoticeEffect notice) {
        if (publicDeclarations.stream().anyMatch(declaration -> declaration.round() == session.round()
                && declaration.titleTranslationKey().equals(notice.titleTranslationKey())
                && declaration.subtitleTranslationKey().equals(notice.subtitleTranslationKey())
                && declaration.argument().equals(notice.argument()))) return;
        publicDeclarations.add(new PublicDeclaration(publicDeclarations.size() + 1L, session.round(),
            notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument()));
    }

    private boolean hasDeathAnnouncement(net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement announcement) {
        return publicDeathAnnouncements.contains(announcement);
    }

    List<PublicDeclaration> publicDeclarations() {
        return List.copyOf(publicDeclarations);
    }

    List<net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement> publicDeathAnnouncements() {
        return List.copyOf(publicDeathAnnouncements);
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
            pendingDeathAnnouncements.add(death.victim());
            if (!publicNow) pendingPrivateDeathAnnouncements.add(death.victim());
            if (publicNow) session.presentation().revealLifeState(death.victim());
        }
        if (publicNow && !deaths.isEmpty()) session.views().publishAll();
    }

    void announceDeaths() {
        var victims = session.playersBySeat().stream()
            .filter(player -> pendingDeathAnnouncements.contains(player.id()) && !player.alive()).toList();
        for (var victim : victims) {
            if (pendingPrivateDeathAnnouncements.contains(victim.id())) {
                session.presentation().notice(victim.id(), new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.LIFE_EVENT, "splash.veiled.death.title", "splash.veiled.death.subtitle", "", "life"));
            }
        }
        if (victims.isEmpty()) {
            pendingDeathAnnouncements.clear();
            pendingPrivateDeathAnnouncements.clear();
            return;
        }
        var announcement = new net.methanium.veiled.game.knowledge.presentation.PublicDeathAnnouncement(victims.size() == 1
            ? "splash.veiled.public_death.single" : "splash.veiled.public_death.multiple",
            victims.stream().map(player -> session.playerName(player.id())).collect(java.util.stream.Collectors.joining(", ")));
        if (!hasDeathAnnouncement(announcement)) publicDeathAnnouncements.add(announcement);
        session.presentation().noticeAll(new net.methanium.veiled.game.session.contract.MatchNotice(net.methanium.veiled.game.session.contract.MatchNotice.Kind.LIFE_EVENT, announcement.titleTranslationKey(), "", announcement.argument(), "life"));
        pendingDeathAnnouncements.removeAll(victims.stream().map(player -> player.id()).toList());
        pendingPrivateDeathAnnouncements.removeAll(victims.stream().map(player -> player.id()).toList());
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
        if (concealLifeChanges()) return;
        session.presentation().revealLifeState(playerId);
        session.views().publishAll();
    }

}
