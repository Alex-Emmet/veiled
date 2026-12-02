package net.methanium.veiled.presentation.journal.storage;

import java.io.IOException;
import java.nio.file.Path;
import java.util.Map;
import net.methanium.veiled.Veiled;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.history.output.DetachedHistoryWork;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.presentation.recap.MatchRecapProjector;
import net.methanium.veiled.presentation.recap.FinalMatchProjection;
import net.methanium.veiled.presentation.recap.RecapFactIndex;

public final class PendingNarrativeProjection implements DetachedHistoryWork {
    private final FinalHistorySnapshot history;
    private final ContentCatalog content;
    private final FinalMatchProjection projection;
    private final Path journalPath;
    private PendingNarrativeWrite prepared;

    public PendingNarrativeProjection(FinalHistorySnapshot history, ContentCatalog content,
            FinalMatchProjection projection, Path journalPath) {
        this.history = history;
        this.content = content;
        this.projection = projection;
        this.journalPath = journalPath;
    }

    @Override
    public synchronized void save() throws IOException {
        if (prepared == null) {
            var projector = new MatchRecapProjector();
            var recap = projector.summary(history.result());
            try {
                var facts = new net.methanium.veiled.game.history.output.FinalFactIndex(history.facts());
                var index = new RecapFactIndex(facts.timeline(), facts::fact, projection.abilityNames());
                recap = projector.story(history.result(), index);
                prepared = PendingNarrativeWrite.capture(history.result(), facts, content, recap,
                    sink -> projector.forEachRow(index, sink), journalPath);
            } catch (RuntimeException failure) {
                Veiled.LOGGER.error("Could not project final narrative for match {}", history.result().matchId(), failure);
                prepared = new PendingNarrativeWrite(JournalPaths.narrativeBeside(journalPath),
                    "The selective narrative could not be prepared. See the separate recap history.\n",
                    null, Map.of(), recap, sink -> {});
            }
        }
        prepared.save();
    }
}
