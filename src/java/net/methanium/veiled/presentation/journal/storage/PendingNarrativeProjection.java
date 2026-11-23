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
            var recap = new MatchRecapProjector().summary(history.result());
            try {
                var output = projection.project();
                recap = output.recap();
                prepared = PendingNarrativeWrite.capture(history.result(), output.facts(), content, recap, journalPath);
            } catch (RuntimeException failure) {
                Veiled.LOGGER.error("Could not project final narrative for match {}", history.result().matchId(), failure);
                prepared = new PendingNarrativeWrite(JournalPaths.narrativeBeside(journalPath),
                    "The selective narrative could not be prepared. See the separate recap history.\n",
                    null, Map.of(), recap);
            }
        }
        prepared.save();
    }
}
