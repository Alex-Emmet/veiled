package net.methanium.veiled.game;

import java.util.List;
import java.util.UUID;

import net.methanium.veiled.game.death.DeathRecord;
import net.methanium.veiled.game.win.WinConditionEvaluator;

final class SessionOutcome {
    private final GameSession session;
    private final WinConditionEvaluator winConditions;
    WinConditionEvaluator winConditions() { return winConditions; }
    private GameOutcome outcome;
    private boolean narrativeSaved;
    private boolean narrativeDetached;
    // Keep chained deaths together, and conceal night deaths until the public reveal.
    private final java.util.Set<UUID> pendingDeathAnnouncements = new java.util.HashSet<>();

    SessionOutcome(GameSession session) {
        this.session = session;
        winConditions = new WinConditionEvaluator(session);
    }

    boolean checkWinConditions() {
        if (outcome != null) return true;
        if (!session.resolution().stable()) return false;
        var result = winConditions.evaluate();

        if (result.isPresent()) {
            outcome = result.get();
            long evaluatedAfter = session.ledger().latestFactId();
            List<net.methanium.veiled.game.history.PlayerFinalState> finalPlayers = session.playersBySeat().stream()
                .map(player -> {
                    var role = player.role().definition();
                    return new net.methanium.veiled.game.history.PlayerFinalState(player.id(), player.alive(),
                        new net.methanium.veiled.game.history.RoleSnapshot(role.id(), role.team(), role.archetype()));
                }).toList();
            session.ledger().outcome(session.factContext(), new net.methanium.veiled.game.history.MatchOutcomeRecord(
                outcome, evaluatedAfter, finalPlayers));
            if (session.journal() != null) session.journal().gameEnded(outcome);
            session.audit("game_outcome", outcome.winningTeam() + ":" + outcome.ruleId());
            try {
                saveNarrative();
            } catch (java.io.IOException | RuntimeException exception) {
                net.methanium.veiled.Veiled.LOGGER.error("Could not write narrative dossier for match {}. Shutdown will retry.",
                    session.matchId(), exception);
            }
            return true;
        }

        return false;
    }

    GameOutcome outcome() {
        return outcome;
    }

    boolean narrativePending() {
        return outcome != null && !narrativeSaved && !narrativeDetached
            && session.journal() != null && session.journal().path() != null;
    }

    PendingNarrativeWrite detachNarrativeWrite() {
        if (!narrativePending()) return null;
        var target = net.methanium.veiled.journal.JournalPaths.narrativeBeside(session.journal().path());
        String rendered = new net.methanium.veiled.journal.NarrativeDossierRenderer().render(session);
        narrativeDetached = true;
        return new PendingNarrativeWrite(target, rendered);
    }

    void saveNarrative() throws java.io.IOException {
        if (!narrativePending()) return;
        java.nio.file.Files.writeString(
            net.methanium.veiled.journal.JournalPaths.narrativeBeside(session.journal().path()),
            new net.methanium.veiled.journal.NarrativeDossierRenderer().render(session),
            java.nio.charset.StandardCharsets.UTF_8);
        narrativeSaved = true;
    }

    void onDeathsFinalized(List<DeathRecord> deaths) {
        boolean publicNow = !concealLifeChanges();
        for (DeathRecord death : deaths) {
            pendingDeathAnnouncements.add(death.victim());
            if (!publicNow) session.presentation().splash(death.victim(), "splash.veiled.death.title", "splash.veiled.death.subtitle", "",
                net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
            if (publicNow) session.presentation().revealLifeState(death.victim());
        }
        if (publicNow && !deaths.isEmpty()) session.views().publishAll();
    }

    void announceDeaths() {
        var victims = session.playersBySeat().stream()
            .filter(player -> pendingDeathAnnouncements.contains(player.id()) && !player.alive()).toList();
        pendingDeathAnnouncements.clear();
        if (victims.isEmpty()) return;
        session.presentation().splashAll(victims.size() == 1
                ? "splash.veiled.public_death.single" : "splash.veiled.public_death.multiple", "",
            victims.stream().map(player -> session.playerName(player.id())).collect(java.util.stream.Collectors.joining(", ")),
            net.methanium.veiled.network.notice.UiNoticePriority.LIFE_EVENT, "life");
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
