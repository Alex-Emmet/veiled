package net.methanium.veiled.journal;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Immutable final data that detached storage workers can render and retry after shutdown. */
public record PendingNarrativeWrite(Path path, String text, NarrativeDossier dossier,
        java.util.Map<java.util.UUID, String> names, net.methanium.veiled.recap.model.MatchRecap recap) {
    public PendingNarrativeWrite(Path path, String text) { this(path, text, null, java.util.Map.of(), null); }
    public PendingNarrativeWrite {
        names = java.util.Map.copyOf(names);
    }
    public static PendingNarrativeWrite capture(net.methanium.veiled.game.GameSession session,
            net.methanium.veiled.recap.model.MatchRecap recap) {
        var names = new java.util.LinkedHashMap<java.util.UUID, String>();
        recap.players().forEach(player -> names.put(player.id(), player.name()));
        return new PendingNarrativeWrite(JournalPaths.narrativeBeside(session.journal().path()), null,
            new NarrativeDossierBuilder(session, session.ledger()).build(), names, recap);
    }
    public void save() throws IOException {
        String narrative = dossier == null ? text : new NarrativeDossierRenderer().render(dossier, new JournalFormatter(names));
        Files.writeString(path, narrative, StandardCharsets.UTF_8);
        if (recap != null) {
            Path recapPath = path.resolveSibling(path.getFileName().toString().replaceFirst("\\.md$", "") + ".recap.md");
            Files.writeString(recapPath, new RecapJournalRenderer().render(recap), StandardCharsets.UTF_8);
        }
    }
}
