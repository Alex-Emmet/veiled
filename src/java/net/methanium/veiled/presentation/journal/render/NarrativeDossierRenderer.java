package net.methanium.veiled.presentation.journal.render;

import net.methanium.veiled.presentation.journal.analysis.*;
import net.methanium.veiled.presentation.journal.model.*;

import net.methanium.veiled.game.session.state.*;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;
import net.methanium.veiled.game.session.state.GameSession;

public final class NarrativeDossierRenderer {
    public String render(GameSession session) {
        Map<UUID, String> names = new LinkedHashMap<>();
        session.playersBySeat().forEach(player -> names.put(player.id(), session.playerName(player.id())));
        session.ledger().initialPlayers().forEach(player -> names.putIfAbsent(player.player(), player.username()));
        return render(new NarrativeDossierBuilder(session, session.ledger()).build(), new JournalFormatter(names));
    }

    public String render(NarrativeDossier dossier, JournalFormatter format) {
        StringBuilder text = new StringBuilder("# Veiled post-game narrative dossier\n\n")
            .append("## Narrator rules\n\n").append(NarratorInstructions.POST_GAME).append("\n\n")
            .append("## Public match setup\n\n").append(dossier.publicSetup()).append("\n\n")
            .append("## Post-game player truth\n\n");
        for (var player : dossier.players()) {
            text.append(format.player(player.player())).append("\nStarting actual role: ")
                .append(player.actualIdentity()).append("\nApparent role: ").append(player.apparentIdentity()).append('\n');
            if (dossier.outcome() != null) dossier.outcome().players().stream()
                .filter(finalState -> finalState.player().equals(player.player())).findFirst()
                .ifPresent(finalState -> text.append("Final role: ").append(finalState.identity())
                    .append("\nFinal state: ").append(finalState.alive() ? "alive" : "dead").append('\n'));
            text.append('\n');
        }
        text.append("## Veiled terminology\n\n");
        for (var term : dossier.terminology()) text.append(term.name()).append(" - ").append(term.description()).append('\n');
        text.append("\n## Relevant role descriptions\n\n");
        for (var role : dossier.roles()) text.append(role.identity()).append(" - ").append(role.description()).append('\n');
        text.append("\n## Private information received\n\n");
        for (var information : dossier.information()) {
            text.append("### Fact #").append(information.factId()).append("\n\nRecipient: ")
                .append(format.player(information.recipient())).append("\nTiming: ").append(information.timing())
                .append("\nSource: ").append(information.source()).append("\nDelivered result: ")
                .append(information.deliveredResult()).append('\n');
            if (information.distorted()) text.append("Undistorted result: ").append(information.undistortedResult()).append('\n');
            if (information.reliabilityExplanation() != null)
                text.append("Reliability context: ").append(information.reliabilityExplanation()).append('\n');
            text.append("Knowledge boundary: ").append(information.knowledgeBoundary()).append('\n');
            for (var registration : information.changedRegistrations()) {
                text.append("Registration interaction: ").append(format.player(registration.subject()))
                    .append(" had true identity ").append(registration.actualIdentity()).append(" but registered as ")
                    .append(registration.registeredIdentity()).append(" for this information query.\n");
            }
            text.append('\n');
        }
        text.append("## Selected chronological evidence\n\n");
        for (var fact : dossier.facts()) {
            text.append("Fact #").append(fact.factId()).append(" (round ").append(fact.round()).append(", ")
                .append(fact.phase()).append("): ").append(fact.description()).append('\n');
        }
        text.append("\n## Deterministic story threads\n\n");
        for (var thread : dossier.storyThreads()) {
            text.append("### ").append(thread.title()).append("\n\nSupporting facts: ")
                .append(thread.supportingFacts().stream().map(id -> "#" + id)
                    .collect(java.util.stream.Collectors.joining(", ")))
                .append("\n\n").append(thread.narratorHint()).append("\n\n");
        }
        if (dossier.outcome() != null) {
            text.append("\n## Outcome\n\n").append(dossier.outcome().winningTeam()).append(" wins.\n");
            if (dossier.outcome().reason() != null)
                text.append("Victory condition: ").append(dossier.outcome().reason()).append('\n');
            text.append("Living players:\n");
            for (var player : dossier.outcome().players()) {
                if (player.alive()) text.append("- ").append(format.player(player.player())).append(": ")
                    .append(player.identity()).append('\n');
            }
        }
        return text.toString();
    }
}
