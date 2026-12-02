package net.methanium.veiled.presentation.journal.storage;

import net.methanium.veiled.presentation.journal.analysis.*;
import net.methanium.veiled.presentation.journal.model.*;
import net.methanium.veiled.presentation.journal.render.*;

import net.methanium.veiled.game.session.state.*;

import java.io.IOException;
import net.methanium.veiled.presentation.recap.MatchRecapProjector.Timeline;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

/** Immutable final data that detached storage workers can render and retry after shutdown. */
public record PendingNarrativeWrite(Path path, String text, NarrativeDossier dossier,
        java.util.Map<java.util.UUID, String> names, net.methanium.veiled.presentation.recap.model.MatchRecap recap,
        Timeline timeline)
        implements net.methanium.veiled.game.history.output.DetachedHistoryWork {
    public PendingNarrativeWrite(Path path, String text) { this(path, text, null, java.util.Map.of(), null, null); }
    public PendingNarrativeWrite {
        names = java.util.Map.copyOf(names);
    }
    static PendingNarrativeWrite capture(net.methanium.veiled.game.history.output.FinalResultSnapshot result,
            net.methanium.veiled.game.history.HistoryView history,
            net.methanium.veiled.game.content.ContentCatalog content,
            net.methanium.veiled.presentation.recap.model.MatchRecap recap, Timeline timeline, Path journalPath) {
        var names = new java.util.LinkedHashMap<java.util.UUID, String>();
        recap.players().forEach(player -> names.put(player.id(), player.name()));
        return new PendingNarrativeWrite(JournalPaths.narrativeBeside(journalPath), null,
            new NarrativeDossierBuilder(content, result, history).build(), names, recap, timeline);
    }
    public void save() throws IOException {
        String narrative = dossier == null ? text : new NarrativeDossierRenderer().render(dossier, new JournalFormatter(names));
        Files.writeString(path, narrative, StandardCharsets.UTF_8);
        if (recap != null) {
            Path recapPath = path.resolveSibling(path.getFileName().toString().replaceFirst("\\.md$", "") + ".recap.md");
            try (var out = Files.newBufferedWriter(recapPath, StandardCharsets.UTF_8)) {
                new RecapJournalRenderer().write(recap, timeline, out);
            }
        }
    }
}
