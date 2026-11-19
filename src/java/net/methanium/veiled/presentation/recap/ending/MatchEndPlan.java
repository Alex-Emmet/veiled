package net.methanium.veiled.presentation.recap.ending;

import java.util.List;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.VictoryStory;

public record MatchEndPlan(MatchRecap recap, byte[] content, boolean complete) {
    public static final int MAX_ENTRIES = net.methanium.veiled.game.session.ending.MatchEndPresentation.MAX_ENTRIES;
    public static final int MAX_BYTES = 24 * 1024;

    public MatchEndPlan {
        content = content.clone();
        if (content.length == 0 || content.length > MAX_BYTES || recap.story().subtitles().size() > MAX_ENTRIES)
            throw new IllegalArgumentException("Invalid live result plan");
    }

    @Override public byte[] content() { return content.clone(); }

    public String contentHash() {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static MatchEndPlan fallback(MatchRecap source) {
        var story = new VictoryStory(net.methanium.veiled.presentation.recap.model.RecapMessage.of(
            "result.veiled.details_unavailable"), List.of(), List.of());
        var recap = new MatchRecap(source.matchId(), source.revision(), source.bounds(), source.winningTeam(),
            source.aborted(), source.players(), story, List.of(), List.of(), java.util.Map.of());
        return new MatchEndPlan(recap, RecapCodec.encode(recap), false);
    }

    public static MatchEndPlan prepare(MatchRecap source) {
        var entries = source.story().subtitles();
        int first = Math.max(0, entries.size() - MAX_ENTRIES);
        while (first <= entries.size()) {
            var story = new VictoryStory(source.story().title(), entries.subList(first, entries.size()), List.of());
            var recap = new MatchRecap(source.matchId(), source.revision(), source.bounds(), source.winningTeam(),
                source.aborted(), source.players(), story, List.of(), source.roles(), java.util.Map.of());
            try {
                byte[] content = RecapCodec.encode(recap);
                if (content.length <= MAX_BYTES) return new MatchEndPlan(recap, content, first == 0);
            } catch (IllegalArgumentException ignored) {
                // Try again with fewer story entries.
            }
            first++;
        }
        throw new IllegalArgumentException("Live result does not fit the content limit");
    }
}
