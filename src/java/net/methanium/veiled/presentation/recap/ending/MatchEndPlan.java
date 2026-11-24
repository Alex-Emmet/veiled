package net.methanium.veiled.presentation.recap.ending;

import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.stream.Collectors;
import net.methanium.veiled.game.content.role.definition.Team;
import net.methanium.veiled.game.history.output.FinalResultSnapshot;
import net.methanium.veiled.network.recap.RecapCodec;
import net.methanium.veiled.presentation.recap.model.MatchRecap;
import net.methanium.veiled.presentation.recap.model.PersonalResult;
import net.methanium.veiled.presentation.recap.model.RecapBounds;
import net.methanium.veiled.presentation.recap.model.RecapMessage;
import net.methanium.veiled.presentation.recap.model.RecapPlayer;
import net.methanium.veiled.presentation.recap.model.VictoryStory;

public final class MatchEndPlan {
    public static final int MAX_ENTRIES = net.methanium.veiled.game.session.ending.MatchEndPresentation.MAX_ENTRIES;
    public static final int MAX_BYTES = 24 * 1024;

    private final MatchRecap recap;
    private final byte[] content;
    private final boolean complete;
    private final String contentHash;
    private final Map<UUID, PersonalResult> personalResults;

    private MatchEndPlan(MatchRecap recap, byte[] content, boolean complete, Map<UUID, PersonalResult> personalResults) {
        if (content.length == 0 || content.length > MAX_BYTES || recap.story().subtitles().size() > MAX_ENTRIES)
            throw new IllegalArgumentException("Invalid live result plan");
        this.recap = recap;
        this.content = content.clone();
        this.complete = complete;
        contentHash = hash(this.content);
        this.personalResults = personalResults;
    }

    public MatchRecap recap() { return recap; }
    public byte[] content() { return content.clone(); }
    public boolean complete() { return complete; }
    public String contentHash() { return contentHash; }

    public PersonalResult personalResult(UUID player) {
        return personalResults.getOrDefault(player, PersonalResult.NO_CONTEST);
    }

    private static String hash(byte[] content) {
        try {
            return java.util.HexFormat.of().formatHex(java.security.MessageDigest.getInstance("SHA-256").digest(content));
        } catch (java.security.NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    public static MatchEndPlan fallback(MatchRecap source) {
        return fallback(source.matchId(), source.revision(), source.bounds(), source.winningTeam(), source.aborted(),
            personalResults(source));
    }

    public static MatchEndPlan fallback(FinalResultSnapshot source) {
        boolean aborted = source.decision() == null;
        Team winner = aborted ? Team.NEUTRAL : source.decision().outcome().winningTeam();
        var results = source.players().stream().collect(Collectors.toUnmodifiableMap(
            FinalResultSnapshot.Player::id, player -> PersonalResult.forTeams(player.team(), winner)));
        return fallback(source.matchId(), MatchRecap.INITIAL_REVISION,
            new RecapBounds(source.evaluatedAfterFactId(), source.throughFactId()), winner, aborted, results);
    }

    private static MatchEndPlan fallback(UUID matchId, long revision, RecapBounds bounds, Team winner,
            boolean aborted, Map<UUID, PersonalResult> results) {
        var story = new VictoryStory(RecapMessage.of("result.veiled.details_unavailable"), List.of(), List.of());
        var recap = new MatchRecap(matchId, revision, bounds, winner, aborted, List.of(), story, List.of());
        return new MatchEndPlan(recap, RecapCodec.encode(recap), false, results);
    }

    private static Map<UUID, PersonalResult> personalResults(MatchRecap recap) {
        return recap.players().stream().collect(Collectors.toUnmodifiableMap(RecapPlayer::id, RecapPlayer::result));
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
                if (content.length <= MAX_BYTES) return new MatchEndPlan(recap, content, first == 0, personalResults(source));
            } catch (IllegalArgumentException ignored) {
                // Try again with fewer story entries.
            }
            first++;
        }
        throw new IllegalArgumentException("Live result does not fit the content limit");
    }
}
