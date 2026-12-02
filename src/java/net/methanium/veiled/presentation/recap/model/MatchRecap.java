package net.methanium.veiled.presentation.recap.model;

import java.util.List;
import java.util.Objects;
import java.util.UUID;
import net.methanium.veiled.game.content.role.definition.Team;

public record MatchRecap(UUID matchId, long revision, RecapBounds bounds, Team winningTeam,
        boolean aborted, List<RecapPlayer> players, VictoryStory story, List<RecapRow> rows,
        List<RecapRole> roles, java.util.Map<String, String> settings, FinalPublicHistory publicHistory) {
    public static final long INITIAL_REVISION = 1;

    public MatchRecap(UUID matchId, long revision, RecapBounds bounds, Team winningTeam, boolean aborted,
            List<RecapPlayer> players, VictoryStory story, List<RecapRow> rows) {
        this(matchId, revision, bounds, winningTeam, aborted, players, story, rows, List.of(), java.util.Map.of());
    }
    public MatchRecap(UUID matchId, long revision, RecapBounds bounds, Team winningTeam, boolean aborted,
            List<RecapPlayer> players, VictoryStory story, List<RecapRow> rows,
            List<RecapRole> roles, java.util.Map<String, String> settings) {
        this(matchId, revision, bounds, winningTeam, aborted, players, story, rows, roles, settings, FinalPublicHistory.EMPTY);
    }

    public MatchRecap withPublicHistory(FinalPublicHistory history) {
        return new MatchRecap(matchId, revision, bounds, winningTeam, aborted, players, story, rows, roles, settings, history);
    }

    public MatchRecap {
        Objects.requireNonNull(matchId); Objects.requireNonNull(bounds); Objects.requireNonNull(winningTeam);
        Objects.requireNonNull(story); Objects.requireNonNull(publicHistory); players = List.copyOf(players); rows = List.copyOf(rows);
        roles = List.copyOf(roles); settings = java.util.Map.copyOf(settings);
    }
}
