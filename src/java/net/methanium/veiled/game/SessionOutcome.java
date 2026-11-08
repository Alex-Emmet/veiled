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
    private boolean narrativeSaved;
    private boolean narrativeDetached;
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
        if (!session.resolution().stable()) return false;
        if (session.selectedRoles().hasPendingRetaliation()) return false;
        var result = winConditions.evaluate();

        if (result.isPresent()) {
            outcome = result.get();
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
        new PendingNarrativeWrite(net.methanium.veiled.journal.JournalPaths.narrativeBeside(session.journal().path()),
            new net.methanium.veiled.journal.NarrativeDossierRenderer().render(session)).save();
        narrativeSaved = true;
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
