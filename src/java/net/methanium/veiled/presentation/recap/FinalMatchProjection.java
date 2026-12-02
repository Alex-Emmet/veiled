package net.methanium.veiled.presentation.recap;

import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.content.ContentCatalog;
import net.methanium.veiled.game.history.output.FinalHistorySnapshot;
import net.methanium.veiled.network.projection.gameplay.PlayerViewService;
import net.methanium.veiled.presentation.recap.ending.MatchEndPlan;
import net.methanium.veiled.presentation.recap.model.FinalPublicHistory;

public final class FinalMatchProjection {
    public record Identity(UUID room, UUID match, long throughFact, long outcomeFact, long generation) {}
    public record Compact(MatchEndPlan plan, RuntimeException failure) {}

    private final Identity identity;
    private final FinalHistorySnapshot history;
    private final Map<String, String> abilityNames;
    private volatile Compact compact;

    public FinalMatchProjection(Identity identity, FinalHistorySnapshot history, ContentCatalog content) {
        this.identity = Objects.requireNonNull(identity);
        this.history = Objects.requireNonNull(history);
        this.abilityNames = RecapFactIndex.abilityNames(content);
        var boundary = history.result();
        if (!identity.match().equals(boundary.matchId()) || identity.throughFact() != boundary.throughFactId()
                || identity.outcomeFact() != boundary.outcomeFactId())
            throw new IllegalArgumentException("Final projection identity does not match history");
    }

    public Identity identity() { return identity; }
    public FinalHistorySnapshot history() { return history; }
    public Map<String, String> abilityNames() { return abilityNames; }
    public Compact compact() { return compact; }

    public Compact prepareCompact() {
        var projector = new MatchRecapProjector();
        try {
            var facts = new RecapFactIndex(history.facts(), abilityNames);
            compact = new Compact(MatchEndPlan.prepare(projector.story(history.result(), facts)), null);
        } catch (RuntimeException failure) {
            compact = new Compact(MatchEndPlan.fallback(history.result()), failure);
        }
        return compact;
    }

    public static FinalPublicHistory publicHistory(FinalHistorySnapshot.PublicHistory history) {
        return new FinalPublicHistory(history.actions().stream().map(PlayerViewService::publicActionView).toList(),
            history.declarations(), history.deathAnnouncements());
    }
}
