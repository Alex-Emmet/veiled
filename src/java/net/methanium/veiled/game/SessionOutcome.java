package net.methanium.veiled.game;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.action.PublicNoticeEffect;
import net.methanium.veiled.game.presentation.PublicDeclaration;
import net.methanium.veiled.game.win.WinConditionEvaluator;
import net.methanium.veiled.journal.PendingNarrativeWrite;

final class SessionOutcome {
    private final GameSession session;
    private final WinConditionEvaluator winConditions;
    WinConditionEvaluator winConditions() { return winConditions; }
    private GameOutcome outcome;
    private net.methanium.veiled.game.win.WinDecision committedDecision;
    private final net.methanium.veiled.game.win.WinTraceRecorder winTrace = new net.methanium.veiled.game.win.WinTraceRecorder();
    private final net.methanium.veiled.game.win.ResultContextRecorder resultContext = new net.methanium.veiled.game.win.ResultContextRecorder();
    private boolean narrativeDetached;
    private PendingNarrativeWrite preparedNarrative;
    // Keep chained deaths together, and conceal night deaths until the public reveal.
    private final java.util.Set<UUID> pendingDeathAnnouncements = new java.util.HashSet<>();
    // Private night death screens must also wait for required death choices to resolve.
    private final java.util.Set<UUID> pendingPrivateDeathAnnouncements = new java.util.HashSet<>();
    // Without a presentation acknowledgement, retain every public announcement in the summary.
    private final List<net.methanium.veiled.game.presentation.PublicDeathAnnouncement> publicDeathAnnouncements = new java.util.ArrayList<>();
    private final List<PublicDeclaration> publicDeclarations = new java.util.ArrayList<>();

    void recordPublicDeclaration(PublicNoticeEffect notice) {
        if (publicDeclarations.stream().anyMatch(declaration -> declaration.round() == session.round()
                && declaration.titleTranslationKey().equals(notice.titleTranslationKey())
                && declaration.subtitleTranslationKey().equals(notice.subtitleTranslationKey())
                && declaration.argument().equals(notice.argument()))) return;
        publicDeclarations.add(new PublicDeclaration(publicDeclarations.size() + 1L, session.round(),
            notice.titleTranslationKey(), notice.subtitleTranslationKey(), notice.argument()));
    }

    private boolean hasDeathAnnouncement(net.methanium.veiled.game.presentation.PublicDeathAnnouncement announcement) {
        return publicDeathAnnouncements.contains(announcement);
    }

    List<PublicDeclaration> publicDeclarations() {
        return List.copyOf(publicDeclarations);
    }

    List<net.methanium.veiled.game.presentation.PublicDeathAnnouncement> publicDeathAnnouncements() {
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
            net.methanium.veiled.game.win.VictoryEvidenceRecorder.record(session, committedDecision);
            long evaluatedAfter = session.ledger().latestFactId();
            List<net.methanium.veiled.game.history.PlayerFinalState> finalPlayers = session.playersBySeat().stream()
                .map(player -> {
                    var role = player.role().definition();
                    return new net.methanium.veiled.game.history.PlayerFinalState(player.id(), player.alive(),
                        new net.methanium.veiled.game.history.RoleSnapshot(role.id(), player.effectiveTeam(), role.archetype()));
                }).toList();
            session.ledger().outcome(session.factContext(), new net.methanium.veiled.game.history.MatchOutcomeRecord(
                outcome, evaluatedAfter, finalPlayers));
            if (session.journal() != null) session.journal().gameEnded(outcome);
            session.audit("game_outcome", outcome.winningTeam() + ":" + outcome.ruleId());
            return true;
        }

        return false;
    }

    GameOutcome outcome() {
        return outcome;
    }

    net.methanium.veiled.game.win.WinDecision committedDecision() { return committedDecision; }

    boolean narrativePending() {
        return (outcome != null || session.sealedRecap() != null) && !narrativeDetached
            && session.journal() != null && session.journal().path() != null;
    }

    PendingNarrativeWrite detachNarrativeWrite() {
        if (!narrativePending()) return null;
        if (preparedNarrative == null) session.sealRecapHistory();
        if (preparedNarrative == null) return null;
        narrativeDetached = true;
        return preparedNarrative;
    }

    void prepareNarrative(net.methanium.veiled.recap.model.MatchRecap recap) {
        if (!narrativePending() || preparedNarrative != null) return;
        try {
            preparedNarrative = PendingNarrativeWrite.capture(session, recap);
        } catch (RuntimeException failure) {
            net.methanium.veiled.Veiled.LOGGER.error("Could not capture final journal for match {}", session.matchId(), failure);
            preparedNarrative = new PendingNarrativeWrite(net.methanium.veiled.journal.JournalPaths.narrativeBeside(session.journal().path()),
                "The selective narrative could not be prepared. See the separate recap history.\n", null, java.util.Map.of(), recap);
        }
    }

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
                session.presentation().splash(victim.id(), "splash.veiled.death.title", "splash.veiled.death.subtitle", "",
                    net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
            }
        }
        if (victims.isEmpty()) {
            pendingDeathAnnouncements.clear();
            pendingPrivateDeathAnnouncements.clear();
            return;
        }
        var announcement = new net.methanium.veiled.game.presentation.PublicDeathAnnouncement(victims.size() == 1
            ? "splash.veiled.public_death.single" : "splash.veiled.public_death.multiple",
            victims.stream().map(player -> session.playerName(player.id())).collect(java.util.stream.Collectors.joining(", ")));
        if (!hasDeathAnnouncement(announcement)) publicDeathAnnouncements.add(announcement);
        session.presentation().splashAll(announcement.titleTranslationKey(), "", announcement.argument(),
            net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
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
